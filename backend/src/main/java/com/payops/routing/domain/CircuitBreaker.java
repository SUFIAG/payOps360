package com.payops.routing.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Derives a provider's circuit state from its recent outcomes, so every application instance
 * reaches the same verdict from the same data without shared in-memory state.
 *
 * <ul>
 *   <li>CLOSED: fewer than {@code failureThreshold} consecutive failures (newest first) in the window.</li>
 *   <li>OPEN: the threshold is reached and the newest failure is younger than the cool-down.</li>
 *   <li>HALF_OPEN: the threshold is reached but the cool-down has elapsed; the next payment is a
 *       trial. A success closes the circuit again, a failure re-opens it.</li>
 * </ul>
 */
public final class CircuitBreaker {

    /** @param success false only for failures that say the provider itself is unavailable (retryable) */
    public record Outcome(Instant at, boolean success) {
    }

    private CircuitBreaker() {
    }

    public static CircuitState evaluate(List<Outcome> outcomes, CircuitBreakerPolicy policy, Instant now) {
        Instant since = now.minus(policy.window());
        List<Outcome> recent = outcomes.stream()
                .filter(o -> o.at() != null && o.at().isAfter(since) && !o.at().isAfter(now))
                .sorted(Comparator.comparing(Outcome::at).reversed())
                .toList();
        int consecutive = 0;
        for (Outcome outcome : recent) {
            if (outcome.success()) {
                break;
            }
            consecutive++;
        }
        if (consecutive < policy.failureThreshold()) {
            return CircuitState.CLOSED;
        }
        Instant newestFailure = recent.get(0).at();
        return Duration.between(newestFailure, now).compareTo(policy.coolDown()) < 0
                ? CircuitState.OPEN : CircuitState.HALF_OPEN;
    }
}
