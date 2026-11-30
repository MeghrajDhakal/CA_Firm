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
 * In-memory fixed-window rate limiter supporting both unconditional request buckets
 * (public endpoints) and failure-only resettable buckets (login and MFA challenges).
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

    public static String userIpKey(String username, String clientIp) {
        String safeUser = (username == null || username.isBlank())
                ? "anonymous"
                : username.trim().toLowerCase(Locale.ROOT);
        String safeIp = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
        return safeUser + "@" + safeIp;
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
                return new WindowCounter(nowEpochSec, 1);
            }
            return new WindowCounter(existing.windowStartEpochSec(), existing.count() + 1);
        });

        boolean allowed = counter.count() <= maxCount;
        long retryAfter = Math.max(1L, winSec - (nowEpochSec - counter.windowStartEpochSec()));
        long remaining = Math.max(0L, maxCount - counter.count());
        return new RateLimitDecision(allowed, remaining, retryAfter);
    }

    /**
     * Checks whether a failure-only bucket has reached its failure limit without incrementing it.
     */
    public RateLimitDecision checkStatus(
            String clientKey,
            String bucketName,
            int maxFailures,
            long windowSecOverride) {
        int limit = Math.max(1, maxFailures);
        long winSec = Math.max(1L, windowSecOverride);
        String compositeKey = buildCompositeKey(clientKey, bucketName);
        long nowEpochSec = Instant.now(clock).getEpochSecond();

        WindowCounter current = counters.computeIfPresent(compositeKey, (key, existing) ->
                (nowEpochSec - existing.windowStartEpochSec() >= winSec) ? null : existing);
        if (current == null) {
            return new RateLimitDecision(true, limit, 1L);
        }
        boolean allowed = current.count() < limit;
        long retryAfter = Math.max(1L, winSec - (nowEpochSec - current.windowStartEpochSec()));
        long remaining = Math.max(0L, limit - current.count());
        return new RateLimitDecision(allowed, remaining, retryAfter);
    }

    /**
     * Records a failed attempt against a failure-only bucket.
     */
    public RateLimitDecision recordFailure(
            String clientKey,
            String bucketName,
            int maxFailures,
            long windowSecOverride) {
        int limit = Math.max(1, maxFailures);
        long winSec = Math.max(1L, windowSecOverride);
        String compositeKey = buildCompositeKey(clientKey, bucketName);
        long nowEpochSec = Instant.now(clock).getEpochSecond();

        WindowCounter updated = counters.compute(compositeKey, (key, existing) -> {
            if (existing == null || nowEpochSec - existing.windowStartEpochSec() >= winSec) {
                return new WindowCounter(nowEpochSec, 1);
            }
            return new WindowCounter(existing.windowStartEpochSec(), existing.count() + 1);
        });
        boolean allowed = updated.count() < limit;
        long retryAfter = Math.max(1L, winSec - (nowEpochSec - updated.windowStartEpochSec()));
        long remaining = Math.max(0L, limit - updated.count());
        return new RateLimitDecision(allowed, remaining, retryAfter);
    }

    /**
     * Resets a specific key+bucket (e.g., resetting a username+IP counter after a successful login).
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

    private record WindowCounter(long windowStartEpochSec, int count) {}
}
