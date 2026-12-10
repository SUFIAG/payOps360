package com.payops.aml.domain;

import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.References;
import com.payops.shared.domain.Severity;

import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

/**
 * An AML investigation of one customer. Immutable: every change returns a new instance, which the
 * repository saves with optimistic locking on {@link #version()}.
 *
 * <p>SLA: a case is due {@link #slaFor(Severity)} after it opens (tightened when a more severe
 * alert joins); escalation restarts the clock with {@link #ESCALATION_SLA} for the filing decision.
 */
public record AmlCase(Long id, long organizationId, String reference, String customerRef, AmlCaseStatus status,
                      Severity severity, Long assigneeUserId, String assigneeEmail, Instant slaDueAt,
                      Long escalatedBy, String escalatedByEmail, Instant escalatedAt, String strReference,
                      Instant strFiledAt, Long closedBy, String closedByEmail, Instant closedAt, Instant createdAt,
                      Instant updatedAt, long version) {

    public static final Duration ESCALATION_SLA = Duration.ofHours(48);
    public static final int MAX_NOTE = 2000;
    private static final Pattern STR_REFERENCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ._/-]{0,99}");

    public static Duration slaFor(Severity severity) {
        return switch (severity) {
            case CRITICAL -> Duration.ofHours(24);
            case HIGH -> Duration.ofHours(72);
            case MEDIUM, LOW -> Duration.ofDays(5);
        };
    }

    public static AmlCase open(long organizationId, String customerRef, Severity severity, Instant now) {
        return new AmlCase(null, organizationId, References.next("AML"), customerRef, AmlCaseStatus.OPEN, severity,
                null, null, now.plus(slaFor(severity)), null, null, null, null, null, null, null, null, now, now, 0);
    }

    public boolean overdue(Instant now) {
        return status.isActive() && slaDueAt != null && slaDueAt.isBefore(now);
    }

    /** A more severe alert joined: raise the severity and pull the due date in if that makes it earlier. */
    public AmlCase withAlertSeverity(Severity alertSeverity) {
        if (!alertSeverity.isAtLeast(severity) || alertSeverity == severity) {
            return this;
        }
        Instant due = slaDueAt;
        if (status != AmlCaseStatus.ESCALATED) {
            Instant tighter = createdAt.plus(slaFor(alertSeverity));
            due = tighter.isBefore(slaDueAt) ? tighter : slaDueAt;
        }
        return new AmlCase(id, organizationId, reference, customerRef, status, alertSeverity, assigneeUserId,
                assigneeEmail, due, escalatedBy, escalatedByEmail, escalatedAt, strReference, strFiledAt, closedBy,
                closedByEmail, closedAt, createdAt, updatedAt, version);
    }

    /**
     * Moves the case. Escalating, sending back and closing as a false positive need a note.
     * Reporting goes through {@link #fileReport}.
     *
     * @throws AmlFourEyesRequiredException when the person who escalated the case closes it
     */
    public AmlCase moveTo(AmlCaseStatus target, long actorId, String actorEmail, String note, Instant now) {
        if (target == AmlCaseStatus.REPORTED) {
            throw new DomainException("AML_STR_DETAILS_REQUIRED", "Record the STR reference and filing time to report");
        }
        checkTransition(target);
        boolean needsNote = target == AmlCaseStatus.ESCALATED || target == AmlCaseStatus.CLOSED_FALSE_POSITIVE
                || (status == AmlCaseStatus.ESCALATED && target == AmlCaseStatus.INVESTIGATING);
        if (needsNote && (note == null || note.isBlank())) {
            throw new DomainException("AML_NOTE_REQUIRED", "A note is required to move the case to " + target);
        }
        checkFourEyes(target, actorId);
        Long assignee = assigneeUserId;
        String assigneeMail = assigneeEmail;
        if (target == AmlCaseStatus.INVESTIGATING && assignee == null) {
            assignee = actorId;
            assigneeMail = actorEmail;
        }
        Instant due = slaDueAt;
        Long escBy = escalatedBy;
        String escByEmail = escalatedByEmail;
        Instant escAt = escalatedAt;
        if (target == AmlCaseStatus.ESCALATED) {
            due = now.plus(ESCALATION_SLA);
            escBy = actorId;
            escByEmail = actorEmail;
            escAt = now;
        }
        boolean closing = target.isClosed();
        return new AmlCase(id, organizationId, reference, customerRef, target, severity, assignee, assigneeMail, due,
                escBy, escByEmail, escAt, strReference, strFiledAt, closing ? actorId : null,
                closing ? actorEmail : null, closing ? now : null, createdAt, now, version);
    }

    /**
     * Records the suspicious transaction report filed with the FIU (SAFIU) and closes the case as REPORTED.
     *
     * @param filedAt when the STR was filed; not in the future
     */
    public AmlCase fileReport(String reportReference, Instant filedAt, long actorId, String actorEmail, Instant now) {
        checkTransition(AmlCaseStatus.REPORTED);
        String ref = reportReference == null ? "" : reportReference.trim();
        if (!STR_REFERENCE.matcher(ref).matches()) {
            throw new DomainException("AML_STR_REFERENCE_INVALID",
                    "The STR reference must be 1-100 letters, digits, spaces or . _ / -");
        }
        if (filedAt == null || filedAt.isAfter(now.plus(Duration.ofMinutes(5)))) {
            throw new DomainException("AML_STR_FILED_AT_INVALID", "The filing time must not be in the future");
        }
        if (filedAt.isBefore(createdAt.minus(Duration.ofDays(1)))) {
            throw new DomainException("AML_STR_FILED_AT_INVALID", "The filing time is before the case was opened");
        }
        checkFourEyes(AmlCaseStatus.REPORTED, actorId);
        return new AmlCase(id, organizationId, reference, customerRef, AmlCaseStatus.REPORTED, severity,
                assigneeUserId, assigneeEmail, slaDueAt, escalatedBy, escalatedByEmail, escalatedAt, ref, filedAt,
                actorId, actorEmail, now, createdAt, now, version);
    }

    /** Assigns the case; {@code null} unassigns it. Only active cases can be reassigned. */
    public AmlCase assign(Long userId, String email, Instant now) {
        if (!status.isActive()) {
            throw new ConflictException("AML_CASE_CLOSED", "Case " + reference + " is closed");
        }
        return new AmlCase(id, organizationId, reference, customerRef, status, severity, userId,
                userId == null ? null : email, slaDueAt, escalatedBy, escalatedByEmail, escalatedAt, strReference,
                strFiledAt, closedBy, closedByEmail, closedAt, createdAt, now, version);
    }

    private void checkTransition(AmlCaseStatus target) {
        if (status.isClosed()) {
            throw new ConflictException("AML_CASE_CLOSED", "Case " + reference + " is already " + status);
        }
        if (!status.canTransitionTo(target)) {
            throw new DomainException("AML_ILLEGAL_TRANSITION",
                    "Case " + reference + " cannot move from " + status + " to " + target);
        }
    }

    private void checkFourEyes(AmlCaseStatus target, long actorId) {
        if (status == AmlCaseStatus.ESCALATED && target.isClosed() && escalatedBy != null && escalatedBy == actorId) {
            throw new AmlFourEyesRequiredException();
        }
    }
}
