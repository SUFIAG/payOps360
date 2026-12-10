package com.payops.routing.domain;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CircuitBreakerTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
    private static final CircuitBreakerPolicy POLICY = new CircuitBreakerPolicy(3, Duration.ofMinutes(10),
            Duration.ofSeconds(60));

    private static CircuitBreaker.Outcome fail(long secondsAgo) {
        return new CircuitBreaker.Outcome(NOW.minusSeconds(secondsAgo), false);
    }

    private static CircuitBreaker.Outcome ok(long secondsAgo) {
        return new CircuitBreaker.Outcome(NOW.minusSeconds(secondsAgo), true);
    }

    @Test
    void closedBelowTheThreshold() {
        assertThat(CircuitBreaker.evaluate(List.of(), POLICY, NOW)).isEqualTo(CircuitState.CLOSED);
        assertThat(CircuitBreaker.evaluate(List.of(fail(5), fail(10)), POLICY, NOW)).isEqualTo(CircuitState.CLOSED);
    }

    @Test
    void opensAfterConsecutiveFailuresWithinTheWindow() {
        assertThat(CircuitBreaker.evaluate(List.of(fail(30), fail(10), fail(20)), POLICY, NOW))
                .isEqualTo(CircuitState.OPEN);
    }

    @Test
    void aSuccessBreaksTheStreak() {
        assertThat(CircuitBreaker.evaluate(List.of(fail(5), fail(10), ok(15), fail(20), fail(25)), POLICY, NOW))
                .isEqualTo(CircuitState.CLOSED);
    }

    @Test
    void halfOpensAfterTheCoolDownAndClosesOnSuccessOrReopensOnFailure() {
        List<CircuitBreaker.Outcome> tripped = new ArrayList<>(List.of(fail(90), fail(100), fail(110)));
        assertThat(CircuitBreaker.evaluate(tripped, POLICY, NOW)).isEqualTo(CircuitState.HALF_OPEN);

        List<CircuitBreaker.Outcome> trialOk = new ArrayList<>(tripped);
        trialOk.add(ok(1));
        assertThat(CircuitBreaker.evaluate(trialOk, POLICY, NOW)).isEqualTo(CircuitState.CLOSED);

        List<CircuitBreaker.Outcome> trialFailed = new ArrayList<>(tripped);
        trialFailed.add(fail(1));
        assertThat(CircuitBreaker.evaluate(trialFailed, POLICY, NOW)).isEqualTo(CircuitState.OPEN);
    }

    @Test
    void failuresOutsideTheWindowAreForgotten() {
        assertThat(CircuitBreaker.evaluate(List.of(fail(700), fail(800), fail(900)), POLICY, NOW))
                .isEqualTo(CircuitState.CLOSED);
    }

    @Test
    void policyValidation() {
        assertThatThrownBy(() -> new CircuitBreakerPolicy(0, Duration.ofMinutes(1), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CircuitBreakerPolicy(3, Duration.ofMinutes(1), Duration.ofMinutes(2)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
