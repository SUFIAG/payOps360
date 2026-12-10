package com.payops.kyc.domain;

/** Customer risk. Drives the periodic review interval and whether a second person must sign off. */
public enum RiskLevel {
    LOW(3), MEDIUM(2), HIGH(1);

    private final int reviewYears;

    RiskLevel(int reviewYears) {
        this.reviewYears = reviewYears;
    }

    public int reviewYears() {
        return reviewYears;
    }
}
