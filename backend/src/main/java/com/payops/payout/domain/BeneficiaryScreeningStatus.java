package com.payops.payout.domain;

/** Sanctions-screening state of a beneficiary. PENDING_REVIEW and BLOCKED stop payouts to it. */
public enum BeneficiaryScreeningStatus {
    /** Screened, no potential match. */
    CLEAR,
    /** Screening could not run (no list loaded); payouts are not blocked, as for payments. */
    NOT_SCREENED,
    /** Potential match: payouts are blocked until a compliance reviewer decides. */
    PENDING_REVIEW,
    /** A reviewer decided the potential match is a false positive. */
    CLEARED,
    /** A reviewer confirmed the match: payouts to this beneficiary are blocked. */
    BLOCKED;

    public boolean blocksPayout() {
        return this == PENDING_REVIEW || this == BLOCKED;
    }
}
