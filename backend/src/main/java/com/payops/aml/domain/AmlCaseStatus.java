package com.payops.aml.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Case workflow.
 *
 * <pre>
 * OPEN ──► INVESTIGATING ──► ESCALATED ──► REPORTED (STR filed)
 *   │            │    ▲          │
 *   │            │    └──────────┤ (sent back for more investigation)
 *   ▼            ▼               ▼
 *   └──────► CLOSED_FALSE_POSITIVE ◄┘
 * </pre>
 */
public enum AmlCaseStatus {
    OPEN,
    INVESTIGATING,
    ESCALATED,
    REPORTED,
    CLOSED_FALSE_POSITIVE;

    private static final Map<AmlCaseStatus, Set<AmlCaseStatus>> TRANSITIONS = Map.of(
            OPEN, EnumSet.of(INVESTIGATING, CLOSED_FALSE_POSITIVE),
            INVESTIGATING, EnumSet.of(ESCALATED, CLOSED_FALSE_POSITIVE),
            ESCALATED, EnumSet.of(REPORTED, CLOSED_FALSE_POSITIVE, INVESTIGATING),
            REPORTED, EnumSet.noneOf(AmlCaseStatus.class),
            CLOSED_FALSE_POSITIVE, EnumSet.noneOf(AmlCaseStatus.class));

    public static final Set<AmlCaseStatus> ACTIVE = EnumSet.of(OPEN, INVESTIGATING, ESCALATED);

    public boolean canTransitionTo(AmlCaseStatus target) {
        return TRANSITIONS.get(this).contains(target);
    }

    public boolean isActive() {
        return ACTIVE.contains(this);
    }

    public boolean isClosed() {
        return this == REPORTED || this == CLOSED_FALSE_POSITIVE;
    }
}
