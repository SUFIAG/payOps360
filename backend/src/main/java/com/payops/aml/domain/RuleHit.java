package com.payops.aml.domain;

import com.payops.shared.domain.Severity;

import java.util.List;
import java.util.Map;

/**
 * A rule that fired for a payment.
 *
 * @param reason            plain-English explanation, stored with the alert
 * @param relatedReferences the payments that together triggered the rule (the evaluated one included)
 * @param facts             the measured values and thresholds, for the case file
 */
public record RuleHit(AmlRuleType rule, Severity severity, String reason, List<String> relatedReferences,
                      Map<String, String> facts) {

    public RuleHit {
        relatedReferences = List.copyOf(relatedReferences);
        facts = Map.copyOf(facts);
    }
}
