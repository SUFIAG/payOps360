package com.payops.payment.application.port.output;

import com.payops.payment.domain.FraudVerdict;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Real-time fraud rules evaluation of a payment at ingestion, right after risk scoring.
 * Implementations must be fast (in-process) and must not throw.
 */
public interface FraudCheckPort {

    /** @return the verdict, or null when the payment was not evaluated */
    FraudVerdict check(FraudInput input);

    /**
     * @param cardBin       optional first 6-8 card digits (used only for fraud rules, never stored on the payment)
     * @param customerEmail optional customer e-mail (only its domain is used, never stored on the payment)
     */
    record FraudInput(long organizationId, String paymentReference, String customerRef, BigDecimal amount,
                      String currency, String country, String cardBin, String customerEmail, int modelScore,
                      Instant at, long actorUserId, String actorEmail) {
    }

    /** Used when no fraud module is present. */
    FraudCheckPort NONE = input -> null;
}
