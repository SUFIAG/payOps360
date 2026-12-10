package com.payops.fraud.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** A REVIEW / BLOCK decision (or a shadow-mode would-be decision) on one payment. */
public record FraudCase(Long id, long organizationId, String paymentReference, FraudDecision decision,
                        CaseStatus status, int score, Integer ruleSetVersion, List<String> reasons, BigDecimal amount,
                        String currency, String customerRef, String country, String reviewedBy, String reviewNote,
                        Instant reviewedAt, Instant createdAt) {

    public FraudCase {
        reasons = List.copyOf(reasons == null ? List.of() : reasons);
    }
}
