package com.payops.fraud.domain;

import com.payops.shared.domain.DomainException;

/**
 * Score bands of an organisation: a total score at or above {@code reviewAt} holds the payment
 * for review, at or above {@code blockAt} blocks it.
 */
public record FraudThresholds(int reviewAt, int blockAt) {

    public static final int MAX = 10_000;
    public static final FraudThresholds DEFAULT = new FraudThresholds(50, 80);

    public FraudThresholds {
        if (reviewAt < 1 || blockAt > MAX || reviewAt >= blockAt) {
            throw new DomainException("INVALID_THRESHOLDS",
                    "Thresholds must satisfy 1 <= review < block <= " + MAX);
        }
    }

    public FraudDecision decide(int score) {
        if (score >= blockAt) {
            return FraudDecision.BLOCK;
        }
        return score >= reviewAt ? FraudDecision.REVIEW : FraudDecision.ALLOW;
    }
}
