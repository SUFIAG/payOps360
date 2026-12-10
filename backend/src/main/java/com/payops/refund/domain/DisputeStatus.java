package com.payops.refund.domain;

public enum DisputeStatus {
    OPEN,
    EVIDENCE_SUBMITTED,
    WON,
    LOST,
    ACCEPTED;

    public boolean isOpen() {
        return this == OPEN || this == EVIDENCE_SUBMITTED;
    }

    /** The merchant lost the funds. */
    public boolean isLoss() {
        return this == LOST || this == ACCEPTED;
    }
}
