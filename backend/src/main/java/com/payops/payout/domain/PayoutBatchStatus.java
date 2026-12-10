package com.payops.payout.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Life cycle of a payout batch:
 * DRAFT -> PENDING_APPROVAL -> APPROVED -> PROCESSING -> COMPLETED | PARTIALLY_FAILED | FAILED,
 * or REJECTED (by a checker) / CANCELLED (before approval).
 */
public enum PayoutBatchStatus {
    DRAFT,
    PENDING_APPROVAL,
    APPROVED,
    PROCESSING,
    COMPLETED,
    PARTIALLY_FAILED,
    FAILED,
    REJECTED,
    CANCELLED;

    private static final Map<PayoutBatchStatus, Set<PayoutBatchStatus>> NEXT = Map.of(
            DRAFT, EnumSet.of(PENDING_APPROVAL, CANCELLED),
            PENDING_APPROVAL, EnumSet.of(APPROVED, REJECTED, CANCELLED),
            APPROVED, EnumSet.of(PROCESSING),
            PROCESSING, EnumSet.of(COMPLETED, PARTIALLY_FAILED, FAILED));

    public boolean canTransitionTo(PayoutBatchStatus next) {
        return NEXT.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return NEXT.getOrDefault(this, Set.of()).isEmpty();
    }
}
