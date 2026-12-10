package com.payops.shared.adapter.ratelimit;

import com.github.fppt.jedismock.RedisServer;
import com.payops.shared.application.RateLimiter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    private static final Duration MINUTE = Duration.ofMinutes(1);

    static final class MovableClock extends Clock {
        Instant now = Instant.parse("2026-12-07T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Behaviour every adapter must share. */
    static void slidingWindowContract(RateLimiter limiter, MovableClock clock) {
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire("k", 3, MINUTE)).isZero();
        }
        assertThat(limiter.peek("k", 3, MINUTE)).isPositive();
        assertThat(limiter.tryAcquire("k", 3, MINUTE)).isBetween(1L, 60L);
        assertThat(limiter.tryAcquire("other", 3, MINUTE)).as("keys are independent").isZero();

        clock.now = clock.now.plusSeconds(61);
        assertThat(limiter.peek("k", 3, MINUTE)).isZero();
        assertThat(limiter.peek("k", 3, MINUTE)).as("peek records nothing").isZero();
        assertThat(limiter.tryAcquire("k", 3, MINUTE)).isZero();
        assertThat(limiter.peek("never-seen", 1, MINUTE)).isZero();
    }

    @Nested
    class InMemory {

        @Test
        void slidingWindow() {
            MovableClock clock = new MovableClock();
            slidingWindowContract(new InMemoryRateLimiter(clock), clock);
        }

        @Test
        void keyFloodEvictsIdleKeysOnlyNotEveryBudget() {
            MovableClock clock = new MovableClock();
            InMemoryRateLimiter limiter = new InMemoryRateLimiter(clock, 100);
            assertThat(limiter.tryAcquire("victim", 1, MINUTE)).isZero();
            for (int i = 0; i < 99; i++) {
                limiter.tryAcquire("flood-" + i, 1, MINUTE);
                // The victim keeps hitting its budget, so it stays recently used.
                assertThat(limiter.tryAcquire("victim", 1, MINUTE)).isPositive();
            }
            assertThat(limiter.tryAcquire("victim", 1, MINUTE)).isPositive();
        }
    }

    @Nested
    class Redis {

        private RedisServer server;
        private LettuceConnectionFactory factory;
        private final MovableClock clock = new MovableClock();
        private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

        @BeforeEach
        void start() throws IOException {
            server = RedisServer.newRedisServer().start();
            factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(server.getHost(), server.getBindPort()));
            factory.afterPropertiesSet();
            factory.start();
        }

        @AfterEach
        void stop() throws IOException {
            factory.destroy();
            if (server != null) {
                server.stop();
            }
        }

        @Test
        void slidingWindowIsSharedByEveryInstance() {
            StringRedisTemplate redis = template();
            RedisRateLimiter instanceA = new RedisRateLimiter(redis, clock, meters);
            RedisRateLimiter instanceB = new RedisRateLimiter(redis, clock, meters);
            slidingWindowContract(instanceA, clock);

            clock.now = clock.now.plusSeconds(120);
            assertThat(instanceA.tryAcquire("shared", 2, MINUTE)).isZero();
            assertThat(instanceB.tryAcquire("shared", 2, MINUTE)).isZero();
            assertThat(instanceA.tryAcquire("shared", 2, MINUTE)).as("budget spans instances").isPositive();
            assertThat(meters.counter("payops.ratelimit.fallback").count()).isZero();
        }

        @Test
        void fallsBackToLocalBudgetsWhenRedisIsDown() throws IOException {
            RedisRateLimiter limiter = new RedisRateLimiter(template(), clock, meters);
            server.stop();
            server = null;

            assertThat(limiter.tryAcquire("k", 1, MINUTE)).isZero();
            assertThat(limiter.tryAcquire("k", 1, MINUTE)).as("still limited, per instance").isPositive();
            assertThat(meters.counter("payops.ratelimit.fallback").count()).isEqualTo(2);
        }

        private StringRedisTemplate template() {
            StringRedisTemplate template = new StringRedisTemplate(factory);
            template.afterPropertiesSet();
            return template;
        }
    }
}
