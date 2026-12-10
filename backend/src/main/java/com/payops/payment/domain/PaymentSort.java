package com.payops.payment.domain;

/**
 * Sort order for payment lists and exports. Only indexed or cheap columns are offered.
 */
public record PaymentSort(Field field, boolean ascending) {

    public static final PaymentSort NEWEST_FIRST = new PaymentSort(Field.CREATED_AT, false);

    public enum Field {
        CREATED_AT, AMOUNT, STATUS, RISK_SCORE, CUSTOMER, LATENCY
    }

    public PaymentSort {
        field = field == null ? Field.CREATED_AT : field;
    }
}
