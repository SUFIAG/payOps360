package com.payops.refund.domain;

public enum RefundStatus {
    REQUESTED,
    APPROVED,
    SUBMITTED,
    SUCCEEDED,
    FAILED,
    REJECTED;

    /** Whether the refund still claims part of the payment amount. */
    public boolean countsTowardsPayment() {
        return this != REJECTED && this != FAILED;
    }
}
