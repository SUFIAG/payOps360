package com.payops.payout.domain;

/** One credit transfer of a batch. PENDING, PROCESSING, RETRY and SUBMITTED are still open. */
public enum PayoutItemStatus {
    PENDING,
    /** Claimed by the processor; a claim older than the lease is taken over again. */
    PROCESSING,
    /** A transient provider error; tried again at nextAttemptAt with the same idempotency key. */
    RETRY,
    /** Sent to the bank in a pain.001 file; waiting for the bank's pain.002 status report. */
    SUBMITTED,
    SUCCEEDED,
    FAILED,
    CANCELLED;

    public boolean isOpen() {
        return this == PENDING || this == PROCESSING || this == RETRY || this == SUBMITTED;
    }
}
