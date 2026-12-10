package com.payops.schedule.domain;

public enum RunStatus {
    /** Claimed; the payment is being created (only visible inside the runner's transaction). */
    PENDING,
    SUCCEEDED,
    FAILED,
    /** A missed occurrence (the service was down) that was not executed, by the catch-up policy. */
    SKIPPED
}
