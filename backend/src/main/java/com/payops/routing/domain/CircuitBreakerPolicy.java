package com.payops.routing.domain;

import java.time.Duration;

/**
 * @param failureThreshold consecutive retryable failures that trip the circuit
 * @param window           only outcomes this recent count
 * @param coolDown         how long an open circuit stays open before it half-opens
 */
public record CircuitBreakerPolicy(int failureThreshold, Duration window, Duration coolDown) {

    public CircuitBreakerPolicy {
        if (failureThreshold < 1) {
            throw new IllegalArgumentException("failureThreshold must be at least 1");
        }
        if (window == null || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("window must be positive");
        }
        if (coolDown == null || coolDown.isNegative() || coolDown.compareTo(window) >= 0) {
            throw new IllegalArgumentException("coolDown must be non-negative and shorter than the window");
        }
    }
}
