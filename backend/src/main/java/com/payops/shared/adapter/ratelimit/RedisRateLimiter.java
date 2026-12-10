package com.payops.shared.adapter.ratelimit;

import com.payops.shared.application.RateLimiter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sliding-window limiter on Redis (AWS ElastiCache in production), so every backend
 * instance shares the same budgets. One sorted set per key holds the hit timestamps;
 * a Lua script trims, counts and adds atomically, and the key expires with the window.
 * <p>
 * When Redis is unreachable the limiter degrades to a per-instance {@link InMemoryRateLimiter}
 * (fail-safe rather than fail-open), counts it in {@code payops.ratelimit.fallback}
 * and logs at most once a minute.
 */
@Slf4j
public class RedisRateLimiter implements RateLimiter {

    static final String KEY_PREFIX = "payops:rl:";

    private static final RedisScript<Long> SLIDING_WINDOW = RedisScript.of("""
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
            if redis.call('ZCARD', key) >= limit then
              local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
              local retry = tonumber(oldest[2]) + window - now
              if retry < 1 then retry = 1 end
              return retry
            end
            if ARGV[4] ~= '' then
              redis.call('ZADD', key, now, ARGV[4])
              redis.call('PEXPIRE', key, window)
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final RateLimiter fallback;
    private final Counter fallbackCounter;
    private final AtomicLong lastWarning = new AtomicLong();

    public RedisRateLimiter(StringRedisTemplate redis, Clock clock, MeterRegistry meters) {
        this.redis = redis;
        this.clock = clock;
        this.fallback = new InMemoryRateLimiter(clock);
        this.fallbackCounter = Counter.builder("payops.ratelimit.fallback")
                .description("Rate-limit checks served by the local fallback because Redis failed")
                .register(meters);
    }

    @Override
    public long tryAcquire(String key, int limit, Duration window) {
        return check(key, limit, window, true);
    }

    @Override
    public long peek(String key, int limit, Duration window) {
        return check(key, limit, window, false);
    }

    private long check(String key, int limit, Duration window, boolean record) {
        long now = clock.millis();
        try {
            // An empty member means "peek": trim and count, but record nothing.
            String member = record ? now + ":" + UUID.randomUUID() : "";
            Long retryMillis = redis.execute(SLIDING_WINDOW, List.of(KEY_PREFIX + key),
                    String.valueOf(now), String.valueOf(window.toMillis()), String.valueOf(limit), member);
            return retryMillis == null || retryMillis <= 0 ? 0 : (retryMillis + 999) / 1000;
        } catch (DataAccessException ex) {
            fallbackCounter.increment();
            long previous = lastWarning.get();
            if (now - previous > 60_000 && lastWarning.compareAndSet(previous, now)) {
                log.warn("Redis rate limiter unavailable, using the per-instance fallback: {}", ex.getMessage());
            }
            return record ? fallback.tryAcquire(key, limit, window) : fallback.peek(key, limit, window);
        }
    }
}
