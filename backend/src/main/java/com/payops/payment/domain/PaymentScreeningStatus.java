package com.payops.payment.domain;

/** Sanctions screening outcome of a payment's counterparty; null on a payment means not screened. */
public enum PaymentScreeningStatus {
    CLEAR,
    POTENTIAL_MATCH,
    CONFIRMED_MATCH,
    NOT_SCREENED
}
