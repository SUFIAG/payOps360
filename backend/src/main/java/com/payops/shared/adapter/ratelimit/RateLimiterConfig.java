package com.payops.shared.adapter.ratelimit;

import com.payops.shared.application.RateLimiter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;

/**
 * Picks the rate-limit store: Redis when {@code payops.redis.enabled=true}
 * (env {@code REDIS_ENABLED}), otherwise in-memory (single instance only).
 */
@Configuration(proxyBeanMethods = false)
class RateLimiterConfig {

    @Bean
    @ConditionalOnProperty(name = "payops.redis.enabled", havingValue = "true")
    RateLimiter redisRateLimiter(StringRedisTemplate redis, Clock clock, MeterRegistry meters) {
        return new RedisRateLimiter(redis, clock, meters);
    }

    @Bean
    @ConditionalOnProperty(name = "payops.redis.enabled", havingValue = "false", matchIfMissing = true)
    RateLimiter inMemoryRateLimiter(Clock clock) {
        return new InMemoryRateLimiter(clock);
    }
}
