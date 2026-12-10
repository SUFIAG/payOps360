package com.payops.fraud.application.port.input;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Real-time fraud evaluation of a payment at ingestion. */
public interface FraudScreeningUseCase {

    /**
     * Evaluates the payment against the organisation's current rule set and lists. REVIEW and
     * BLOCK decisions open a fraud case and are audited; shadow-only escalations are recorded
     * as SHADOW cases. Never throws: an internal failure yields ALLOW with an explanatory reason.
     */
    Verdict screen(Request request);

    /**
     * @param cardBin       optional first 6-8 card digits
     * @param customerEmail optional; only its domain is used
     * @param modelScore    the risk model's 0-100 score
     */
    record Request(long organizationId, String paymentReference, String customerRef, BigDecimal amount,
                   String currency, String country, String cardBin, String customerEmail, int modelScore,
                   Instant at, long actorUserId, String actorEmail) {
    }

    /** @param decision ALLOW, REVIEW or BLOCK */
    record Verdict(String decision, int score, Integer ruleSetVersion, List<String> reasons) {
    }
}
