package com.payops.screening.domain;

/** Screening outcome of one payment counterparty. */
public enum ScreeningStatus {
    CLEAR,
    POTENTIAL_MATCH,
    CONFIRMED_MATCH,
    /** Screening could not run (no list loaded or an internal error); the payment was not blocked. */
    NOT_SCREENED
}
