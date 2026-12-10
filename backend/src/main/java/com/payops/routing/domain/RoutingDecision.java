package com.payops.routing.domain;

import java.time.Instant;
import java.util.List;

/**
 * The stored record of how one payment was routed.
 */
public record RoutingDecision(Long id, long organizationId, String paymentReference, Long ruleId, String ruleName,
                              RoutingStrategy strategy, String chosenProvider, boolean failedOver,
                              List<CandidateEvaluation> candidates, List<String> reasons,
                              List<RoutingAttempt> attempts, Instant createdAt) {

    public RoutingDecision {
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
        attempts = attempts == null ? List.of() : List.copyOf(attempts);
    }

    public static RoutingDecision of(long organizationId, RoutingPlan plan, List<RoutingAttempt> attempts,
                                     Instant at) {
        RoutingAttempt last = attempts.get(attempts.size() - 1);
        return new RoutingDecision(null, organizationId, null, plan.ruleId(), plan.ruleName(), plan.strategy(),
                last.providerCode(), attempts.size() > 1, plan.candidates(), plan.reasons(), attempts, at);
    }

    public RoutingDecision withId(long newId) {
        return new RoutingDecision(newId, organizationId, paymentReference, ruleId, ruleName, strategy, chosenProvider,
                failedOver, candidates, reasons, attempts, createdAt);
    }
}
