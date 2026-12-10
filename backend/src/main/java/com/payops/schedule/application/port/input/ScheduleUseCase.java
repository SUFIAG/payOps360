package com.payops.schedule.application.port.input;

import com.payops.payment.domain.PaymentMethod;
import com.payops.schedule.domain.Frequency;
import com.payops.schedule.domain.PaymentSchedule;
import com.payops.schedule.domain.ScheduleRun;
import com.payops.schedule.domain.ScheduleStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.util.List;

/** Scheduled and recurring payments: management and history. */
public interface ScheduleUseCase {

    PaymentSchedule create(Actor actor, CreateCommand command, RequestContext context);

    /**
     * The next occurrences a rule would produce from now (at most five, and at most
     * {@code maxOccurrences}). Without a time zone the organisation's zone is used.
     */
    Preview preview(long organizationId, RuleCommand rule, Integer maxOccurrences);

    PageResult<PaymentSchedule> search(long organizationId, ScheduleStatus status, PageQuery page);

    PaymentSchedule get(long organizationId, long scheduleId);

    PageResult<ScheduleRun> runs(long organizationId, long scheduleId, PageQuery page);

    PaymentSchedule pause(Actor actor, long scheduleId, String reason, RequestContext context);

    PaymentSchedule resume(Actor actor, long scheduleId, RequestContext context);

    PaymentSchedule cancel(Actor actor, long scheduleId, RequestContext context);

    /** Executes the next occurrence immediately (ACTIVE or PAUSED schedules) and moves to the one after. */
    ScheduleRun runNow(Actor actor, long scheduleId, RequestContext context);

    /** {@code timeZone} is an IANA id; blank means the organisation's time zone. */
    record RuleCommand(Frequency frequency, DayOfWeek dayOfWeek, Integer dayOfMonth, Month monthOfYear,
                       LocalDate startDate, LocalDate endDate, LocalTime timeOfDay, String timeZone) {
    }

    /** {@code currency} defaults to SAR. {@code maxOccurrences} null means unlimited. */
    record CreateCommand(String name, BigDecimal amount, String currency, PaymentMethod method, String providerCode,
                         String customerRef, String description, String country, RuleCommand rule,
                         Integer maxOccurrences) {
    }

    record Preview(String timeZone, List<Instant> occurrences) {
    }
}
