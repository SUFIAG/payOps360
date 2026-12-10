package com.payops.routing.domain;

import java.util.List;
import java.util.Optional;

/**
 * The outcome of rule evaluation for one payment.
 *
 * @param ruleId        the rule that applied; null for the implicit default
 * @param candidates    every target in strategy order, with its verdict
 * @param eligibleOrder provider codes to try, best first (healthy, then half-open trials, then degraded)
 * @param reasons       plain-language explanation, in order
 */
public record RoutingPlan(Long ruleId, String ruleName, RoutingStrategy strategy, List<CandidateEvaluation> candidates,
                          List<String> eligibleOrder, List<String> reasons) {

    public RoutingPlan {
        candidates = List.copyOf(candidates);
        eligibleOrder = List.copyOf(eligibleOrder);
        reasons = List.copyOf(reasons);
    }

    public Optional<String> first() {
        return eligibleOrder.stream().findFirst();
    }
}
