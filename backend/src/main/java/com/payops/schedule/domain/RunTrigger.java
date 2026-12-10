package com.payops.schedule.domain;

public enum RunTrigger {
    /** Picked up by the runner when due. */
    SCHEDULED,
    /** "Run now" by a user: the next occurrence executed ahead of time. */
    MANUAL
}
