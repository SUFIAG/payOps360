package com.payops.routing.domain;

import java.math.BigDecimal;

/**
 * One target provider as the strategy ranked it.
 *
 * @param rank   1-based position after the strategy ordered the targets
 * @param score  what the strategy ranked by (fee, success rate or weight), null for PRIORITY
 * @param detail human-readable explanation
 */
public record CandidateEvaluation(String providerCode, int rank, CandidateVerdict verdict, BigDecimal score,
                                  String detail) {

    public boolean eligible() {
        return verdict.eligible();
    }
}
