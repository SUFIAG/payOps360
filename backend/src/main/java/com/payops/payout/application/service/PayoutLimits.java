package com.payops.payout.application.service;

import java.time.Duration;

/**
 * Payout tuning, built from configuration (payops.payouts.*).
 *
 * @param maxBatchItems   most items in one batch (JSON or CSV)
 * @param maxAttempts     sends per item before a transient error becomes a failure
 * @param retryBackoff    delay before the first retry; doubles per attempt
 * @param claimSize       items sent per processor run
 * @param processingLease after this long a claimed item counts as abandoned and is claimed again
 */
public record PayoutLimits(int maxBatchItems, int maxAttempts, Duration retryBackoff, int claimSize,
                           Duration processingLease) {
}
