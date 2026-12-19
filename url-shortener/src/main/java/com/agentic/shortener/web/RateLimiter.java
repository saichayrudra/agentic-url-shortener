package com.agentic.shortener.web;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory token bucket per client key. Good for a single instance; a multi-instance
 * deployment would move the buckets to a shared store (see docs/RISKS.md).
 */
public class RateLimiter {

    private static final int MAX_TRACKED_KEYS = 100_000;

    private final int capacity;
    private final double refillPerMilli;
    private final Clock clock;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimiter(int capacity, int refillPerMinute, Clock clock) {
        if (capacity < 1 || refillPerMinute < 1) {
            throw new IllegalArgumentException("capacity and refill must be positive");
        }
        this.capacity = capacity;
        this.refillPerMilli = refillPerMinute / 60_000.0;
        this.clock = clock;
    }

    /** Takes one token; returns 0 when allowed, otherwise the seconds to wait before retrying. */
    public long tryAcquire(String key) {
        if (buckets.size() > MAX_TRACKED_KEYS) {
            evictFullBuckets();
        }
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(capacity, clock.millis()));
        synchronized (bucket) {
            refill(bucket);
            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                return 0;
            }
            double missing = 1 - bucket.tokens;
            return Math.max(1, (long) Math.ceil(missing / refillPerMilli / 1000.0));
        }
    }

    private void refill(Bucket bucket) {
        long now = clock.millis();
        long elapsed = Math.max(0, now - bucket.updatedAt);
        bucket.tokens = Math.min(capacity, bucket.tokens + elapsed * refillPerMilli);
        bucket.updatedAt = now;
    }

    private void evictFullBuckets() {
        buckets.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                refill(e.getValue());
                return e.getValue().tokens >= capacity;
            }
        });
    }

    int trackedKeys() {
        return buckets.size();
    }

    private static final class Bucket {
        double tokens;
        long updatedAt;

        Bucket(double tokens, long updatedAt) {
            this.tokens = tokens;
            this.updatedAt = updatedAt;
        }
    }
}
