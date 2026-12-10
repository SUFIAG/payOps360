package com.payops.shared.application;

import java.time.Duration;

/**
 * Output port: sliding-window rate budgets shared by every application instance
 * (Redis in production, in-memory on a single node).
 */
public interface RateLimiter {

    /**
     * Records one hit for {@code key} when the budget allows it.
     *
     * @return {@code 0} when the hit was accepted, otherwise the seconds until the next hit fits
     */
    long tryAcquire(String key, int limit, Duration window);

    /**
     * Checks the budget without recording a hit.
     *
     * @return {@code 0} when one more hit would be accepted, otherwise the seconds to wait
     */
    long peek(String key, int limit, Duration window);

    /** Records one hit or throws {@link com.payops.shared.domain.RateLimitExceededException}. */
    default void acquire(String key, int limit, Duration window) {
        long retryAfter = tryAcquire(key, limit, window);
        if (retryAfter > 0) {
            throw new com.payops.shared.domain.RateLimitExceededException(retryAfter);
        }
    }
}
