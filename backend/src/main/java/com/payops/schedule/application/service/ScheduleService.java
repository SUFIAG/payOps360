package com.payops.schedule.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.schedule.application.port.input.ScheduleRunnerUseCase;
import com.payops.schedule.application.port.input.ScheduleUseCase;
import com.payops.schedule.application.port.output.OrganizationZonePort;
import com.payops.schedule.application.port.output.ScheduleAlertPort;
import com.payops.schedule.application.port.output.ScheduleRepository;
import com.payops.schedule.application.port.output.ScheduledPaymentPort;
import com.payops.schedule.domain.OccurrenceCalculator;
import com.payops.schedule.domain.PaymentSchedule;
import com.payops.schedule.domain.PaymentTemplate;
import com.payops.schedule.domain.Recurrence;
import com.payops.schedule.domain.RunStatus;
import com.payops.schedule.domain.RunTrigger;
import com.payops.schedule.domain.ScheduleRun;
import com.payops.schedule.domain.ScheduleStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Scheduled payments. The runner claims one due schedule at a time with
 * {@code FOR UPDATE SKIP LOCKED} and, in that transaction:
 * <ol>
 *     <li>applies the catch-up policy: of the occurrences missed since {@code next_run_at}, only the
 *         latest runs; the older ones are recorded SKIPPED;</li>
 *     <li>inserts the run row, unique per (schedule, occurrence), so an occurrence never runs twice;</li>
 *     <li>creates the payment through the payment module with the idempotency key
 *         {@code sched-<id>-<epoch second>} in its own transaction: if this transaction is lost
 *         after the payment committed, the retry gets the same payment back instead of a second one;</li>
 *     <li>records the outcome and moves the schedule to its next occurrence, completing or
 *         auto-pausing it as needed.</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduleService implements ScheduleUseCase, ScheduleRunnerUseCase {

    static final String SKIPPED_REASON = "Missed while the service was unavailable; only the latest missed "
            + "occurrence was executed";
    private static final String RESOURCE = "PAYMENT_SCHEDULE";
    private static final DateTimeFormatter OCCURRENCE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
            .withZone(ZoneOffset.UTC);

    private final ScheduleRepository schedules;
    private final ScheduledPaymentPort payments;
    private final OrganizationZonePort zones;
    private final ScheduleAlertPort alerts;
    private final AuditTrail auditTrail;
    private final TransactionTemplate transactions;
    private final ScheduleSettings settings;
    private final Clock clock;

    // --------------------------------------------------------------- management

    @Override
    public PaymentSchedule create(Actor actor, CreateCommand command, RequestContext context) {
        long org = actor.organizationId();
        PaymentTemplate template = new PaymentTemplate(command.amount(), command.currency(), command.method(),
                command.providerCode(), command.customerRef(), command.description(), command.country());
        if (!payments.providerExists(org, template.providerCode())) {
            throw new DomainException("UNKNOWN_PROVIDER", "No provider with code '" + template.providerCode()
                    + "' exists in this organisation");
        }
        if (command.rule() == null) {
            throw new DomainException("INVALID_SCHEDULE", "A recurrence rule is required");
        }
        Recurrence recurrence = recurrence(org, command.rule());
        PaymentSchedule saved = transactions.execute(tx -> schedules.insert(PaymentSchedule.create(org,
                command.name(), template, recurrence, command.maxOccurrences(), actor.userId(), actor.email(),
                clock.instant())));
        Map<String, String> details = new HashMap<>();
        details.put("name", saved.name());
        details.put("amount", saved.template().amount().toPlainString());
        details.put("currency", saved.template().currency());
        details.put("provider", saved.template().providerCode());
        details.put("frequency", recurrence.frequency().name());
        details.put("timeZone", recurrence.zone().getId());
        details.put("nextRunAt", String.valueOf(saved.nextRunAt()));
        audit(actor, AuditAction.SCHEDULE_CREATED, saved, context, details);
        return saved;
    }

    @Override
    public Preview preview(long organizationId, RuleCommand rule, Integer maxOccurrences) {
        if (rule == null) {
            throw new DomainException("INVALID_SCHEDULE", "A recurrence rule is required");
        }
        Recurrence recurrence = recurrence(organizationId, rule);
        int count = PaymentSchedule.PREVIEW_COUNT;
        if (maxOccurrences != null) {
            if (maxOccurrences < 1) {
                throw new DomainException("INVALID_SCHEDULE", "The maximum number of occurrences must be at least 1");
            }
            count = Math.min(count, maxOccurrences);
        }
        return new Preview(recurrence.zone().getId(),
                OccurrenceCalculator.upcoming(recurrence, clock.instant(), count));
    }

    @Override
    public PageResult<PaymentSchedule> search(long organizationId, ScheduleStatus status, PageQuery page) {
        return schedules.search(organizationId, status, page);
    }

    @Override
    public PaymentSchedule get(long organizationId, long scheduleId) {
        return load(organizationId, scheduleId);
    }

    @Override
    public PageResult<ScheduleRun> runs(long organizationId, long scheduleId, PageQuery page) {
        load(organizationId, scheduleId);
        return schedules.runs(organizationId, scheduleId, page);
    }

    @Override
    public PaymentSchedule pause(Actor actor, long scheduleId, String reason, RequestContext context) {
        return change(actor, scheduleId, context, s -> s.pause(reason, clock.instant()));
    }

    @Override
    public PaymentSchedule resume(Actor actor, long scheduleId, RequestContext context) {
        return change(actor, scheduleId, context, s -> s.resume(clock.instant()));
    }

    @Override
    public PaymentSchedule cancel(Actor actor, long scheduleId, RequestContext context) {
        return change(actor, scheduleId, context, s -> s.cancel(clock.instant()));
    }

    @Override
    public ScheduleRun runNow(Actor actor, long scheduleId, RequestContext context) {
        Processed processed = transactions.execute(tx -> {
            PaymentSchedule schedule = schedules.lockById(actor.organizationId(), scheduleId)
                    .orElseThrow(() -> new NotFoundException("Schedule", scheduleId));
            return process(schedule, RunTrigger.MANUAL, actor, context);
        });
        afterCommit(processed);
        if (processed.run() == null) {
            throw new ConflictException("SCHEDULE_OCCURRENCE_ALREADY_RUN",
                    "That occurrence had already run; the schedule moved on to the next one");
        }
        return processed.run();
    }

    // ------------------------------------------------------------------ runner

    @Override
    public int runDue() {
        int processed = 0;
        while (processed < settings.batchSize()) {
            Processed outcome;
            try {
                outcome = transactions.execute(tx -> schedules.claimDue(clock.instant())
                        .map(s -> process(s, RunTrigger.SCHEDULED, null, RequestContext.internal()))
                        .orElse(null));
            } catch (RuntimeException e) {
                // Infrastructure trouble (database, lock): stop this poll; the next one retries.
                log.error("Scheduled payment runner stopped after {} schedule(s)", processed, e);
                break;
            }
            if (outcome == null) {
                break;
            }
            processed++;
            afterCommit(outcome);
        }
        return processed;
    }

    /** What one processed occurrence produced; {@code run} is null when it had already been recorded. */
    record Processed(PaymentSchedule schedule, ScheduleRun run, boolean autoPaused) {
    }

    /** Runs inside the caller's transaction, with the schedule row locked. */
    private Processed process(PaymentSchedule schedule, RunTrigger trigger, Actor user, RequestContext context) {
        Instant now = clock.instant();
        long org = schedule.organizationId();
        Instant target;
        List<Instant> skipped = List.of();
        if (trigger == RunTrigger.MANUAL) {
            target = schedule.manualOccurrence();
        } else {
            List<Instant> due = new ArrayList<>();
            due.add(schedule.nextRunAt());
            due.addAll(OccurrenceCalculator.between(schedule.recurrence(), schedule.nextRunAt(), now,
                    settings.maxCatchUp()));
            target = due.get(due.size() - 1);
            skipped = due.subList(0, due.size() - 1);
        }
        for (Instant missed : skipped) {
            schedules.insertRunIfAbsent(ScheduleRun.skipped(org, schedule.id(), missed, SKIPPED_REASON, now));
        }

        Optional<ScheduleRun> claimed = schedules.insertRunIfAbsent(
                ScheduleRun.pending(org, schedule.id(), target, trigger, now));
        if (claimed.isEmpty()) {
            // Already recorded (cannot normally happen, the row lock serialises runs): never pay twice.
            log.warn("Occurrence {} of schedule {} already has a run; moving on", target, schedule.id());
            PaymentSchedule moved = schedules.update(schedule.skipPast(target, now));
            return new Processed(moved, null, false);
        }

        ScheduleRun finished;
        String error = null;
        try {
            String reference = payments.create(systemActor(schedule), idempotencyKey(schedule.id(), target),
                    merchantReference(schedule.id(), target), schedule.template());
            finished = schedules.updateRun(claimed.get().succeeded(reference, clock.instant()));
        } catch (ScheduledPaymentPort.PaymentRejected e) {
            error = e.getMessage();
            finished = schedules.updateRun(claimed.get().failed(error, clock.instant()));
        } catch (RuntimeException e) {
            log.error("Schedule {} occurrence {}: payment creation failed unexpectedly", schedule.id(), target, e);
            error = "Unexpected error while creating the payment (" + e.getClass().getSimpleName() + ")";
            finished = schedules.updateRun(claimed.get().failed(error, clock.instant()));
        }

        PaymentSchedule after = schedules.update(schedule.recordRun(target, error == null, error,
                settings.maxConsecutiveFailures(), clock.instant()));
        boolean autoPaused = schedule.status() == ScheduleStatus.ACTIVE && after.status() == ScheduleStatus.PAUSED;

        Map<String, String> details = new HashMap<>();
        details.put("occurrenceAt", target.toString());
        details.put("trigger", trigger.name());
        details.put("status", finished.status().name());
        details.put("scheduleCreatedBy", schedule.createdByEmail());
        if (finished.paymentReference() != null) {
            details.put("paymentReference", finished.paymentReference());
        }
        if (finished.error() != null) {
            details.put("error", finished.error());
        }
        if (!skipped.isEmpty()) {
            details.put("skippedOccurrences", String.valueOf(skipped.size()));
        }
        Actor auditor = user == null ? Actor.system(org) : user;
        audit(auditor, AuditAction.SCHEDULE_RUN, schedule, context, details, finished.status() == RunStatus.FAILED
                ? AuditOutcome.FAILURE : AuditOutcome.SUCCESS);
        if (after.status() != schedule.status()) {
            audit(auditor, AuditAction.SCHEDULE_CHANGED, after, context, transition(schedule, after,
                    autoPaused ? "AUTO_PAUSED" : after.status().name()));
        }
        return new Processed(after, finished, autoPaused);
    }

    private void afterCommit(Processed processed) {
        if (processed == null || !processed.autoPaused()) {
            return;
        }
        try {
            alerts.autoPaused(processed.schedule());
        } catch (RuntimeException e) {
            log.error("Could not raise the auto-pause alert for schedule {}", processed.schedule().id(), e);
        }
    }

    // ------------------------------------------------------------------------

    private PaymentSchedule change(Actor actor, long scheduleId, RequestContext context,
                                   UnaryOperator<PaymentSchedule> transition) {
        PaymentSchedule[] before = new PaymentSchedule[1];
        PaymentSchedule after = transactions.execute(tx -> {
            PaymentSchedule current = schedules.lockById(actor.organizationId(), scheduleId)
                    .orElseThrow(() -> new NotFoundException("Schedule", scheduleId));
            before[0] = current;
            return schedules.update(transition.apply(current));
        });
        audit(actor, AuditAction.SCHEDULE_CHANGED, after, context, transition(before[0], after, null));
        return after;
    }

    private static Map<String, String> transition(PaymentSchedule before, PaymentSchedule after, String reason) {
        Map<String, String> details = new HashMap<>();
        details.put("from", before.status().name());
        details.put("to", after.status().name());
        details.put("nextRunAt", String.valueOf(after.nextRunAt()));
        if (reason != null) {
            details.put("reason", reason);
        }
        if (after.pauseReason() != null) {
            details.put("pauseReason", after.pauseReason());
        }
        return details;
    }

    private Recurrence recurrence(long organizationId, RuleCommand rule) {
        ZoneId zone = rule.timeZone() == null || rule.timeZone().isBlank()
                ? zones.zoneOf(organizationId) : Recurrence.zone(rule.timeZone());
        return Recurrence.of(rule.frequency(), rule.dayOfWeek(), rule.dayOfMonth(), rule.monthOfYear(),
                rule.startDate(), rule.endDate(), rule.timeOfDay(), zone);
    }

    /**
     * Payments are created by the system on behalf of the schedule: no user id (so the payment
     * module does not attribute a manual action to anyone), but the payment history names the
     * schedule and the person who created it.
     */
    static Actor systemActor(PaymentSchedule schedule) {
        String label = "schedule:" + schedule.id() + " (" + schedule.createdByEmail() + ")";
        return new Actor(0L, schedule.organizationId(), label.length() > 320 ? label.substring(0, 320) : label,
                "SYSTEM");
    }

    static String idempotencyKey(long scheduleId, Instant occurrence) {
        return "sched-" + scheduleId + "-" + occurrence.getEpochSecond();
    }

    static String merchantReference(long scheduleId, Instant occurrence) {
        return "SCH-" + scheduleId + "-" + OCCURRENCE_DATE.format(occurrence);
    }

    private PaymentSchedule load(long organizationId, long scheduleId) {
        return schedules.findById(organizationId, scheduleId)
                .orElseThrow(() -> new NotFoundException("Schedule", scheduleId));
    }

    private void audit(Actor actor, AuditAction action, PaymentSchedule schedule, RequestContext context,
                       Map<String, String> details) {
        audit(actor, action, schedule, context, details, AuditOutcome.SUCCESS);
    }

    private void audit(Actor actor, AuditAction action, PaymentSchedule schedule, RequestContext context,
                       Map<String, String> details, AuditOutcome outcome) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.isSystem() ? null : actor.userId(),
                actor.email(), action, RESOURCE, String.valueOf(schedule.id()), outcome, context.ipAddress(),
                context.userAgent(), details, clock.instant()));
    }
}
