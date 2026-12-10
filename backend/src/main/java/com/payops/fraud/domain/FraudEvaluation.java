package com.payops.fraud.domain;

import java.util.List;

/**
 * Result of evaluating one payment.
 *
 * @param score          sum of the weights of the ACTIVE rules that fired
 * @param shadowScore    sum of the weights of the SHADOW rules that fired
 * @param shadowDecision what the decision would be if the shadow rules were active
 * @param ruleSetVersion version of the rule set used; null when the organisation has none
 */
public record FraudEvaluation(FraudDecision decision, int score, int shadowScore, FraudDecision shadowDecision,
                              List<FraudReason> reasons, Integer ruleSetVersion) {

    public FraudEvaluation {
        reasons = List.copyOf(reasons);
    }

    /** True when shadow rules alone would have raised the decision. */
    public boolean shadowEscalates() {
        return shadowDecision.ordinal() > decision.ordinal();
    }

    public List<String> reasonSummaries() {
        return reasons.stream().map(FraudReason::summary).toList();
    }
}
