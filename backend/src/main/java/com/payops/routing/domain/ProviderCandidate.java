package com.payops.routing.domain;

import java.math.BigDecimal;

/**
 * Everything routing knows about one provider when deciding a payment.
 *
 * @param successRate recent success rate in percent, null when unknown
 * @param expectedFee expected fee for this payment in its currency, null when no fee data exists
 */
public record ProviderCandidate(String code, boolean active, ProviderHealth health, BigDecimal successRate,
                                BigDecimal expectedFee, CircuitState circuit) {

    public ProviderCandidate {
        health = health == null ? ProviderHealth.UNKNOWN : health;
        circuit = circuit == null ? CircuitState.CLOSED : circuit;
    }

    CandidateVerdict verdict() {
        if (!active) {
            return CandidateVerdict.INACTIVE;
        }
        if (health == ProviderHealth.DOWN) {
            return CandidateVerdict.DOWN;
        }
        if (circuit == CircuitState.OPEN) {
            return CandidateVerdict.CIRCUIT_OPEN;
        }
        if (health == ProviderHealth.DEGRADED) {
            return CandidateVerdict.DEGRADED_LAST_RESORT;
        }
        return circuit == CircuitState.HALF_OPEN ? CandidateVerdict.HALF_OPEN_TRIAL : CandidateVerdict.ELIGIBLE;
    }
}
