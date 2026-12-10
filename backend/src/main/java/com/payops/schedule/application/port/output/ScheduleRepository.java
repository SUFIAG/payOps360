package com.payops.schedule.application.port.output;

import com.payops.schedule.domain.PaymentSchedule;
import com.payops.schedule.domain.ScheduleRun;
import com.payops.schedule.domain.ScheduleStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.Instant;
import java.util.Optional;

public interface ScheduleRepository {

    PaymentSchedule insert(PaymentSchedule schedule);

    /** Optimistic update: fails with a concurrent-update error when the version moved on. */
    PaymentSchedule update(PaymentSchedule schedule);

    Optional<PaymentSchedule> findById(long organizationId, long id);

    /** Loads and row-locks a schedule until the transaction ends (waits for a concurrent holder). */
    Optional<PaymentSchedule> lockById(long organizationId, long id);

    /**
     * Claims the most overdue ACTIVE schedule with {@code next_run_at <= now}, across tenants,
     * with {@code FOR UPDATE SKIP LOCKED}: concurrent runners never get the same schedule.
     * Must be called inside a transaction.
     */
    Optional<PaymentSchedule> claimDue(Instant now);

    PageResult<PaymentSchedule> search(long organizationId, ScheduleStatus status, PageQuery page);

    /** Inserts the run unless one exists for its (schedule, occurrence); empty when it already existed. */
    Optional<ScheduleRun> insertRunIfAbsent(ScheduleRun run);

    ScheduleRun updateRun(ScheduleRun run);

    PageResult<ScheduleRun> runs(long organizationId, long scheduleId, PageQuery page);
}
