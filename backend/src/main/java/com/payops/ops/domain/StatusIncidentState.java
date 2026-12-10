package com.payops.ops.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Lifecycle of a status item. Incidents move freely between their open states (an incident
 * under monitoring can go back to investigating) and end in RESOLVED. Maintenance windows go
 * SCHEDULED, IN_PROGRESS, COMPLETED, or end CANCELLED before or during the work. Closed items
 * never reopen: a recurrence is a new incident, so the history stays truthful.
 */
public enum StatusIncidentState {
    INVESTIGATING(StatusIncidentKind.INCIDENT, false),
    IDENTIFIED(StatusIncidentKind.INCIDENT, false),
    MONITORING(StatusIncidentKind.INCIDENT, false),
    RESOLVED(StatusIncidentKind.INCIDENT, true),
    SCHEDULED(StatusIncidentKind.MAINTENANCE, false),
    IN_PROGRESS(StatusIncidentKind.MAINTENANCE, false),
    COMPLETED(StatusIncidentKind.MAINTENANCE, true),
    CANCELLED(StatusIncidentKind.MAINTENANCE, true);

    private final StatusIncidentKind kind;
    private final boolean terminal;

    StatusIncidentState(StatusIncidentKind kind, boolean terminal) {
        this.kind = kind;
        this.terminal = terminal;
    }

    public StatusIncidentKind kind() {
        return kind;
    }

    public boolean terminal() {
        return terminal;
    }

    public boolean canMoveTo(StatusIncidentState next) {
        if (terminal || next == null || next.kind != kind) {
            return false;
        }
        return allowedNext().contains(next);
    }

    private Set<StatusIncidentState> allowedNext() {
        return switch (this) {
            case INVESTIGATING, IDENTIFIED, MONITORING -> EnumSet.of(INVESTIGATING, IDENTIFIED, MONITORING, RESOLVED);
            case SCHEDULED -> EnumSet.of(SCHEDULED, IN_PROGRESS, CANCELLED);
            case IN_PROGRESS -> EnumSet.of(IN_PROGRESS, COMPLETED, CANCELLED);
            case RESOLVED, COMPLETED, CANCELLED -> EnumSet.noneOf(StatusIncidentState.class);
        };
    }
}
