package com.dbhattarai.firm.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * In-memory fixed-window rate limiter supporting:
 * - unconditional request consumption (public endpoints),
 * - atomic reserve-and-refund failure buckets (login & MFA endpoints), and
 * - global per-username failure monitoring with once-per-window alert latches.
 */
@Service
public class RateLimitService {

    private final int capacity;
    private final long windowSeconds;
    private final Clock clock;
    private final Map<String, WindowCounter> counters = new ConcurrentHashMap<>();

    @Autowired
    public RateLimitService(
            @Value("${app.rate-limit.public-post.capacity:5}") int capacity,
            @Value("${app.rate-limit.public-post.window-seconds:600}") long windowSeconds) {
        this(capacity, windowSeconds, Clock.systemUTC());
    }

    public RateLimitService(int capacity, long windowSeconds, Clock clock) {
        this.capacity = Math.max(1, capacity);
        this.windowSeconds = Math.max(1, windowSeconds);
        this.clock = clock;
    }

    public static String normalizeUser(String username) {
        if (username == null || username.isBlank()) {
            return "anonymous";
        }
        return username.trim().toLowerCase(Locale.ROOT);
    }

    public static String userIpKey(String username, String clientIp) {
        String safeIp = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
        return normalizeUser(username) + "@" + safeIp;
    }

    public RateLimitDecision tryConsume(String clientKey, String bucketName) {
        return tryConsume(clientKey, bucketName, this.capacity, this.windowSeconds);
    }

    public RateLimitDecision tryConsume(
            String clientKey,
            String bucketName,
            int overrideCapacity,
            long overrideWindowSeconds) {
        int maxCount = Math.max(1, overrideCapacity);
        long winSec = Math.max(1L, overrideWindowSeconds);
        String compositeKey = buildCompositeKey(clientKey, bucketName);
        long nowEpochSec = Instant.now(clock).getEpochSecond();

        WindowCounter counter = counters.compute(compositeKey, (key, existing) -> {
            if (existing == null || nowEpochSec - existing.windowStartEpochSec() >= winSec) {
                return new WindowCounter(nowEpochSec, 1, false);
            }
            return new WindowCounter(existing.windowStartEpochSec(), existing.count() + 1, existing.alerted());
        });

        boolean allowed = counter.count() <= maxCount;
        long retryAfter = Math.max(1L, winSec - (nowEpochSec - counter.windowStartEpochSec()));
        long remaining = Math.max(0L, maxCount - counter.count());
        return new RateLimitDecision(allowed, remaining, retryAfter);
    }

    /**
     * Atomically reserves one failure-budget slot before authentication executes.
     * Succeeds only while {@code count < maxFailures}; rejected requests do not over-increment.
     */
    public RateLimitDecision tryReserve(
            String clientKey,
            String bucketName,
            int maxFailures,
            long windowSecOverride) {
        int limit = Math.max(1, maxFailures);
        long winSec = Math.max(1L, windowSecOverride);
        String compositeKey = buildCompositeKey(clientKey, bucketName);
        long nowEpochSec = Instant.now(clock).getEpochSecond();

        boolean[] reserved = new boolean[]{false};
        WindowCounter counter = counters.compute(compositeKey, (key, existing) -> {
            WindowCounter current = existing;
            if (current == null || nowEpochSec - current.windowStartEpochSec() >= winSec) {
                current = new WindowCounter(nowEpochSec, 0, false);
            }
            if (current.count() >= limit) {
                return current;
            }
            reserved[0] = true;
            return new WindowCounter(current.windowStartEpochSec(), current.count() + 1, current.alerted());
        });

        long retryAfter = Math.max(1L, winSec - (nowEpochSec - counter.windowStartEpochSec()));
        long remaining = Math.max(0L, limit - counter.count());
        return new RateLimitDecision(reserved[0], remaining, retryAfter);
    }

    /**
     * Refunds one previously reserved slot (used on successful authentication or aborted requests).
     */
    public void refund(String clientKey, String bucketName, long windowSecOverride) {
        long winSec = Math.max(1L, windowSecOverride);
        String compositeKey = buildCompositeKey(clientKey, bucketName);
        long nowEpochSec = Instant.now(clock).getEpochSecond();

        counters.computeIfPresent(compositeKey, (key, existing) -> {
            if (nowEpochSec - existing.windowStartEpochSec() >= winSec) {
                return null;
            }
            int nextCount = existing.count() - 1;
            if (nextCount <= 0 && !existing.alerted()) {
                return null;
            }
            return new WindowCounter(existing.windowStartEpochSec(), Math.max(0, nextCount), existing.alerted());
        });
    }

    /**
     * Records a global failure for {@code username} across all IPs and atomically indicates once
     * per window when {@code threshold} has been exceeded.
     */
    public GlobalFailureState recordGlobalFailure(
            String username,
            String bucketName,
            int threshold,
            long windowSecOverride) {
        int limit = Math.max(1, threshold);
        long winSec = Math.max(1L, windowSecOverride);
        String compositeKey = buildCompositeKey(normalizeUser(username), bucketName);
        long nowEpochSec = Instant.now(clock).getEpochSecond();

        boolean[] emitAlert = new boolean[]{false};
        WindowCounter updated = counters.compute(compositeKey, (key, existing) -> {
            WindowCounter current = existing;
            if (current == null || nowEpochSec - current.windowStartEpochSec() >= winSec) {
                current = new WindowCounter(nowEpochSec, 0, false);
            }
            int nextCount = current.count() + 1;
            boolean shouldAlert = !current.alerted() && nextCount > limit;
            if (shouldAlert) {
                emitAlert[0] = true;
            }
            return new WindowCounter(current.windowStartEpochSec(), nextCount, current.alerted() || shouldAlert);
        });

        return new GlobalFailureState(updated.count(), emitAlert[0]);
    }

    /**
     * Reads the current active count without mutating counters (expired windows return 0).
     */
    public int getCurrentCount(String clientKey, String bucketName, long windowSecOverride) {
        long winSec = Math.max(1L, windowSecOverride);
        String compositeKey = buildCompositeKey(clientKey, bucketName);
        long nowEpochSec = Instant.now(clock).getEpochSecond();
        WindowCounter current = counters.get(compositeKey);
        if (current == null || nowEpochSec - current.windowStartEpochSec() >= winSec) {
            return 0;
        }
        return current.count();
    }

    /**
     * Resets a specific key+bucket (e.g., resetting a {@code (username, IP)} budget on valid login).
     */
    public void reset(String clientKey, String bucketName) {
        counters.remove(buildCompositeKey(clientKey, bucketName));
    }

    public void clearBuckets() {
        counters.clear();
    }

    private static String buildCompositeKey(String clientKey, String bucketName) {
        String safeKey = (clientKey == null || clientKey.isBlank()) ? "unknown" : clientKey.trim();
        return bucketName + "|" + safeKey;
    }

    public record RateLimitDecision(boolean allowed, long remaining, long retryAfterSeconds) {}

    public record GlobalFailureState(int count, boolean shouldEmitAlert) {}

    private record WindowCounter(long windowStartEpochSec, int count, boolean alerted) {}
}
