package com.payops.schedule.domain;

import java.time.Instant;

/**
 * One occurrence of a schedule: at most one per (schedule, occurrence instant), which makes the
 * runner idempotent. {@code paymentReference} is set when the payment was created.
 */
public record ScheduleRun(Long id, long organizationId, long scheduleId, Instant occurrenceAt, RunStatus status,
                          RunTrigger trigger, String paymentReference, String error, Instant createdAt,
                          Instant finishedAt) {

    static final int MAX_ERROR = 500;

    public static ScheduleRun pending(long organizationId, long scheduleId, Instant occurrenceAt, RunTrigger trigger,
                                      Instant now) {
        return new ScheduleRun(null, organizationId, scheduleId, occurrenceAt, RunStatus.PENDING, trigger, null, null,
                now, null);
    }

    public static ScheduleRun skipped(long organizationId, long scheduleId, Instant occurrenceAt, String reason,
                                      Instant now) {
        return new ScheduleRun(null, organizationId, scheduleId, occurrenceAt, RunStatus.SKIPPED,
                RunTrigger.SCHEDULED, null, truncate(reason), now, now);
    }

    public ScheduleRun succeeded(String paymentReference, Instant now) {
        return new ScheduleRun(id, organizationId, scheduleId, occurrenceAt, RunStatus.SUCCEEDED, trigger,
                paymentReference, null, createdAt, now);
    }

    public ScheduleRun failed(String error, Instant now) {
        return new ScheduleRun(id, organizationId, scheduleId, occurrenceAt, RunStatus.FAILED, trigger, null,
                truncate(error == null || error.isBlank() ? "Payment could not be created" : error), createdAt, now);
    }

    static String truncate(String value) {
        return value == null || value.length() <= MAX_ERROR ? value : value.substring(0, MAX_ERROR - 1) + "…";
    }
}
