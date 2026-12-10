package com.payops.fraud.domain;

/** Outcome of evaluating a payment against the fraud rules. */
public enum FraudDecision {
    ALLOW, REVIEW, BLOCK
}
