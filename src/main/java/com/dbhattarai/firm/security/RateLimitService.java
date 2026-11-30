package com.dbhattarai.firm.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * In-memory fixed-window rate limiter keyed by client key and bucket name.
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
        String safeKey = (clientKey == null || clientKey.isBlank()) ? "unknown" : clientKey.trim();
        String compositeKey = bucketName + "|" + safeKey;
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

    public void clearBuckets() {
        counters.clear();
    }

    public record RateLimitDecision(boolean allowed, long remaining, long retryAfterSeconds) {}

    private record WindowCounter(long windowStartEpochSec, int count) {}
}
