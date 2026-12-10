package com.payops.aml.domain;

import com.payops.shared.domain.Severity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A rule hit on one payment, attached to its customer's case.
 *
 * @param observedAt the payment's creation time (the moment the rule looked at)
 */
public record AmlAlert(Long id, long organizationId, long caseId, String paymentReference, String customerRef,
                       AmlRuleType rule, Severity severity, String reason, List<String> relatedReferences,
                       Map<String, String> facts, BigDecimal amountSar, Instant observedAt, Instant createdAt) {

    public AmlAlert {
        relatedReferences = relatedReferences == null ? List.of() : List.copyOf(relatedReferences);
        facts = facts == null ? Map.of() : Map.copyOf(facts);
    }

    public static AmlAlert of(long caseId, MonitoredPayment payment, RuleHit hit, Instant now) {
        return new AmlAlert(null, payment.organizationId(), caseId, payment.reference(), payment.customerRef(),
                hit.rule(), hit.severity(), truncate(hit.reason(), 500), hit.relatedReferences(), hit.facts(),
                payment.amountSar(), payment.createdAt(), now);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}
