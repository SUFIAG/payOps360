package com.payops.shared.adapter.ratelimit;

import com.payops.shared.application.RateLimiter;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Single-node sliding-window limiter, used when Redis is not configured (development,
 * tests) and as the fallback while Redis is unreachable.
 * <p>
 * Keys are kept in access order and the least recently used key is evicted beyond
 * {@code maxKeys}. A flood of fresh keys therefore only evicts idle keys; it can no
 * longer wipe every budget at once (the old limiter cleared the whole map).
 */
public class InMemoryRateLimiter implements RateLimiter {

    static final int DEFAULT_MAX_KEYS = 100_000;

    private final Clock clock;
    private final Map<String, Deque<Long>> buckets;

    public InMemoryRateLimiter(Clock clock) {
        this(clock, DEFAULT_MAX_KEYS);
    }

    InMemoryRateLimiter(Clock clock, int maxKeys) {
        this.clock = clock;
        this.buckets = new LinkedHashMap<>(1024, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Deque<Long>> eldest) {
                return size() > maxKeys;
            }
        };
    }

    @Override
    public synchronized long tryAcquire(String key, int limit, Duration window) {
        return check(key, limit, window, true);
    }

    @Override
    public synchronized long peek(String key, int limit, Duration window) {
        return check(key, limit, window, false);
    }

    private long check(String key, int limit, Duration window, boolean record) {
        long now = clock.millis();
        long windowMillis = window.toMillis();
        Deque<Long> hits = record ? buckets.computeIfAbsent(key, k -> new ArrayDeque<>()) : buckets.get(key);
        if (hits == null) {
            return 0;
        }
        while (!hits.isEmpty() && hits.peekFirst() <= now - windowMillis) {
            hits.pollFirst();
        }
        if (hits.size() >= limit) {
            return Math.max(1, (hits.peekFirst() + windowMillis - now + 999) / 1000);
        }
        if (record) {
            hits.addLast(now);
        }
        return 0;
    }
}
