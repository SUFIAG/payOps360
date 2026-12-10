package com.payops.payment.domain;

/** The fraud engine's decision on a payment at ingestion. */
public enum PaymentFraudDecision {
    ALLOW, REVIEW, BLOCK
}
