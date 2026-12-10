package com.payops.payout.domain;

import java.time.Duration;
import java.time.Instant;

/** Exponential back-off for transient provider errors: base, 2x base, 4x base ... capped at one hour. */
public final class RetryPolicy {

    private static final Duration CAP = Duration.ofHours(1);

    private RetryPolicy() {
    }

    /** @param attempts attempts made so far (at least 1) */
    public static Instant nextAttempt(Instant now, int attempts, Duration base) {
        long factor = 1L << Math.min(Math.max(attempts - 1, 0), 20);
        Duration delay = base.multipliedBy(factor);
        return now.plus(delay.compareTo(CAP) > 0 ? CAP : delay);
    }

    public static boolean exhausted(int attempts, int maxAttempts) {
        return attempts >= maxAttempts;
    }
}
