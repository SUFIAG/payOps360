package com.payops.routing.domain;

/** Why a target provider was or was not eligible for a payment. */
public enum CandidateVerdict {
    ELIGIBLE(true),
    HALF_OPEN_TRIAL(true),
    DEGRADED_LAST_RESORT(true),
    UNKNOWN_PROVIDER(false),
    INACTIVE(false),
    DOWN(false),
    CIRCUIT_OPEN(false);

    private final boolean eligible;

    CandidateVerdict(boolean eligible) {
        this.eligible = eligible;
    }

    public boolean eligible() {
        return eligible;
    }
}
