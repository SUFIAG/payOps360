package com.payops.schedule.domain;

import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * A scheduled or recurring payment: a {@link PaymentTemplate} executed at every occurrence of a
 * {@link Recurrence}, optionally limited to {@code maxOccurrences} executed runs.
 * <p>
 * Lifecycle: ACTIVE &harr; PAUSED, then COMPLETED (no occurrence left) or CANCELLED. A schedule
 * pauses itself after a configurable number of consecutive failed runs. Skipped occurrences
 * (missed while the service was down) do not count towards {@code maxOccurrences}.
 * Instances are immutable; every change returns a new one.
 */
public record PaymentSchedule(Long id, long organizationId, String name, PaymentTemplate template,
                              Recurrence recurrence, Integer maxOccurrences, ScheduleStatus status, Instant nextRunAt,
                              Instant lastRunAt, int occurrencesRun, int consecutiveFailures, String pauseReason,
                              Long createdBy, String createdByEmail, Instant createdAt, Instant updatedAt,
                              long version) {

    public static final int PREVIEW_COUNT = 5;

    public PaymentSchedule {
        if (name == null || name.isBlank()) {
            throw new DomainException("INVALID_SCHEDULE", "A schedule name is required");
        }
        name = name.trim();
        if (name.length() > 120) {
            throw new DomainException("INVALID_SCHEDULE", "The schedule name is limited to 120 characters");
        }
        if (maxOccurrences != null && maxOccurrences < 1) {
            throw new DomainException("INVALID_SCHEDULE", "The maximum number of occurrences must be at least 1");
        }
        if (recurrence != null && recurrence.frequency() == Frequency.ONCE) {
            maxOccurrences = 1;
        }
    }

    /** A new ACTIVE schedule whose first run is the first occurrence after {@code now}. */
    public static PaymentSchedule create(long organizationId, String name, PaymentTemplate template,
                                         Recurrence recurrence, Integer maxOccurrences, long createdBy,
                                         String createdByEmail, Instant now) {
        Instant first = OccurrenceCalculator.nextAfter(recurrence, now).orElseThrow(() -> new DomainException(
                "SCHEDULE_HAS_NO_OCCURRENCES", "The schedule has no occurrence in the future: check the start date, "
                + "end date and time of day"));
        return new PaymentSchedule(null, organizationId, name, template, recurrence, maxOccurrences,
                ScheduleStatus.ACTIVE, first, null, 0, 0, null, createdBy, createdByEmail, now, now, 0);
    }

    /** Executed runs still allowed by {@code maxOccurrences} ({@link Integer#MAX_VALUE} when unlimited). */
    public int remainingOccurrences() {
        return maxOccurrences == null ? Integer.MAX_VALUE : Math.max(0, maxOccurrences - occurrencesRun);
    }

    /** The next occurrences, at most {@link #PREVIEW_COUNT}, starting with {@link #nextRunAt()}. */
    public List<Instant> upcoming() {
        if (status.isTerminal() || nextRunAt == null) {
            return List.of();
        }
        int count = Math.min(PREVIEW_COUNT, remainingOccurrences());
        if (count == 0) {
            return List.of();
        }
        ArrayList<Instant> result = new ArrayList<>();
        result.add(nextRunAt);
        result.addAll(OccurrenceCalculator.upcoming(recurrence, nextRunAt, count - 1));
        return result;
    }

    public PaymentSchedule pause(String reason, Instant now) {
        if (status != ScheduleStatus.ACTIVE) {
            throw stateError("pause");
        }
        return with(ScheduleStatus.PAUSED, nextRunAt, lastRunAt, occurrencesRun, consecutiveFailures,
                reason == null || reason.isBlank() ? "Paused by a user" : ScheduleRun.truncate(reason.trim()), now);
    }

    /**
     * Resumes a paused schedule from the next occurrence after {@code now}: occurrences missed
     * while paused are not executed. The failure streak starts again from zero.
     */
    public PaymentSchedule resume(Instant now) {
        if (status != ScheduleStatus.PAUSED) {
            throw stateError("resume");
        }
        Instant from = nextRunAt != null && nextRunAt.isAfter(now) ? null : now;
        Optional<Instant> next = from == null ? Optional.of(nextRunAt) : OccurrenceCalculator.nextAfter(recurrence, from);
        if (next.isEmpty() || remainingOccurrences() == 0) {
            return with(ScheduleStatus.COMPLETED, null, lastRunAt, occurrencesRun, 0, null, now);
        }
        return with(ScheduleStatus.ACTIVE, next.get(), lastRunAt, occurrencesRun, 0, null, now);
    }

    public PaymentSchedule cancel(Instant now) {
        if (status.isTerminal()) {
            throw stateError("cancel");
        }
        return with(ScheduleStatus.CANCELLED, null, lastRunAt, occurrencesRun, consecutiveFailures, pauseReason, now);
    }

    /** "Run now" executes {@link #nextRunAt()} ahead of time; only live schedules can do that. */
    public Instant manualOccurrence() {
        if (status.isTerminal() || nextRunAt == null) {
            throw stateError("run");
        }
        return nextRunAt;
    }

    /**
     * Records an executed run of {@code occurrence} and moves to the next occurrence. Completes
     * the schedule when none is left, and pauses an ACTIVE schedule once
     * {@code failureThreshold} consecutive runs have failed.
     */
    public PaymentSchedule recordRun(Instant occurrence, boolean succeeded, String error, int failureThreshold,
                                     Instant now) {
        int run = occurrencesRun + 1;
        int failures = succeeded ? 0 : consecutiveFailures + 1;
        Optional<Instant> next = OccurrenceCalculator.nextAfter(recurrence, occurrence);
        if (next.isEmpty() || (maxOccurrences != null && run >= maxOccurrences)) {
            return with(ScheduleStatus.COMPLETED, null, now, run, failures, null, now);
        }
        if (!succeeded && status == ScheduleStatus.ACTIVE && failures >= Math.max(1, failureThreshold)) {
            return with(ScheduleStatus.PAUSED, next.get(), now, run, failures, ScheduleRun.truncate(
                    "Paused automatically after " + failures + " consecutive failed runs. Last error: " + error), now);
        }
        return with(status, next.get(), now, run, failures, pauseReason, now);
    }

    /** Moves past an occurrence that already has a run (no execution, no count). */
    public PaymentSchedule skipPast(Instant occurrence, Instant now) {
        Optional<Instant> next = OccurrenceCalculator.nextAfter(recurrence, occurrence);
        if (next.isEmpty()) {
            return with(ScheduleStatus.COMPLETED, null, lastRunAt, occurrencesRun, consecutiveFailures, null, now);
        }
        return with(status, next.get(), lastRunAt, occurrencesRun, consecutiveFailures, pauseReason, now);
    }

    public PaymentSchedule withId(long newId) {
        return new PaymentSchedule(newId, organizationId, name, template, recurrence, maxOccurrences, status,
                nextRunAt, lastRunAt, occurrencesRun, consecutiveFailures, pauseReason, createdBy, createdByEmail,
                createdAt, updatedAt, version);
    }

    private PaymentSchedule with(ScheduleStatus newStatus, Instant next, Instant lastRun, int runs, int failures,
                                 String reason, Instant now) {
        return new PaymentSchedule(id, organizationId, name, template, recurrence, maxOccurrences, newStatus, next,
                lastRun, runs, failures, newStatus == ScheduleStatus.ACTIVE ? null : reason, createdBy,
                createdByEmail, createdAt, now, version);
    }

    private ConflictException stateError(String action) {
        return new ConflictException("SCHEDULE_STATE_INVALID",
                "A " + status.name().toLowerCase(Locale.ROOT) + " schedule cannot " + action);
    }
}
