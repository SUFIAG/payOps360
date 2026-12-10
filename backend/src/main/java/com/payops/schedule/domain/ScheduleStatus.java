package com.payops.schedule.domain;

public enum ScheduleStatus {
    ACTIVE,
    /** Paused by a user or automatically after repeated failures; resumable. */
    PAUSED,
    /** No occurrences left (end date or maximum count reached). Terminal. */
    COMPLETED,
    /** Stopped by a user. Terminal. */
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED;
    }
}
