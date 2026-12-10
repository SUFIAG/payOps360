package com.payops.fraud.domain;

/** The kinds of fraud rule an organisation can configure. */
public enum FraudRuleType {
    /** More than {@code threshold} payments by the same customer within the window (this one included). */
    VELOCITY_COUNT,
    /** The customer's payments within the window (this one included) add up to more than {@code threshold}. */
    VELOCITY_AMOUNT,
    /** The payment amount is above {@code threshold}. */
    AMOUNT_ABOVE,
    /** The payment country is one of {@code values}. */
    COUNTRY_IN_LIST,
    /** The customer reference is one of {@code values}. */
    CUSTOMER_IN_LIST,
    /** The card BIN starts with one of {@code values}. */
    BIN_IN_LIST,
    /** First payment of a customer and the amount is above {@code threshold}. */
    NEW_CUSTOMER_HIGH_AMOUNT,
    /** The currency is not the local currency of the payment country (nor one of {@code values}). */
    CURRENCY_MISMATCH,
    /** The payment happens between {@code startHour} (inclusive) and {@code endHour} (exclusive), organisation time. */
    UNUSUAL_HOUR,
    /** The machine-learning risk model scored the payment at or above {@code threshold} (0-100). */
    MODEL_SCORE_ABOVE;

    public boolean needsThreshold() {
        return this == VELOCITY_COUNT || this == VELOCITY_AMOUNT || this == AMOUNT_ABOVE
                || this == NEW_CUSTOMER_HIGH_AMOUNT || this == MODEL_SCORE_ABOVE;
    }

    public boolean needsWindow() {
        return this == VELOCITY_COUNT || this == VELOCITY_AMOUNT;
    }

    public boolean needsValues() {
        return this == COUNTRY_IN_LIST || this == CUSTOMER_IN_LIST || this == BIN_IN_LIST;
    }
}
