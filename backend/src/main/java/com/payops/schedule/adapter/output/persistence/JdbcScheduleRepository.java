package com.payops.schedule.adapter.output.persistence;

import com.payops.payment.domain.PaymentMethod;
import com.payops.schedule.application.port.output.ScheduleRepository;
import com.payops.schedule.domain.Frequency;
import com.payops.schedule.domain.PaymentSchedule;
import com.payops.schedule.domain.PaymentTemplate;
import com.payops.schedule.domain.Recurrence;
import com.payops.schedule.domain.RunStatus;
import com.payops.schedule.domain.RunTrigger;
import com.payops.schedule.domain.ScheduleRun;
import com.payops.schedule.domain.ScheduleStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.Month;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcScheduleRepository implements ScheduleRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<PaymentSchedule> SCHEDULE = (rs, n) -> {
        Integer dow = nullableInt(rs, "day_of_week");
        Integer dom = nullableInt(rs, "day_of_month");
        Integer moy = nullableInt(rs, "month_of_year");
        Date end = rs.getDate("end_date");
        Recurrence recurrence = new Recurrence(Frequency.valueOf(rs.getString("frequency")),
                dow == null ? null : DayOfWeek.of(dow), dom, moy == null ? null : Month.of(moy),
                rs.getDate("start_date").toLocalDate(), end == null ? null : end.toLocalDate(),
                rs.getTime("time_of_day").toLocalTime(), ZoneId.of(rs.getString("time_zone")));
        PaymentTemplate template = new PaymentTemplate(rs.getBigDecimal("amount"), rs.getString("currency"),
                PaymentMethod.valueOf(rs.getString("method")), rs.getString("provider_code"),
                rs.getString("customer_ref"), rs.getString("description"), rs.getString("country"));
        long createdBy = rs.getLong("created_by");
        Long creator = rs.wasNull() ? null : createdBy;
        return new PaymentSchedule(rs.getLong("id"), rs.getLong("organization_id"), rs.getString("name"), template,
                recurrence, nullableInt(rs, "max_occurrences"), ScheduleStatus.valueOf(rs.getString("status")),
                instant(rs, "next_run_at"), instant(rs, "last_run_at"), rs.getInt("occurrences_run"),
                rs.getInt("consecutive_failures"), rs.getString("pause_reason"), creator,
                rs.getString("created_by_email"), instant(rs, "created_at"), instant(rs, "updated_at"),
                rs.getLong("version"));
    };

    private static final RowMapper<ScheduleRun> RUN = (rs, n) -> new ScheduleRun(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getLong("schedule_id"), instant(rs, "occurrence_at"),
            RunStatus.valueOf(rs.getString("status")), RunTrigger.valueOf(rs.getString("trigger_type")),
            rs.getString("payment_reference"), rs.getString("error"), instant(rs, "created_at"),
            instant(rs, "finished_at"));

    @Override
    public PaymentSchedule insert(PaymentSchedule s) {
        Recurrence r = s.recurrence();
        PaymentTemplate t = s.template();
        Long id = jdbc.queryForObject("""
                INSERT INTO payment_schedules (organization_id, name, amount, currency, method, provider_code,
                    customer_ref, description, country, frequency, day_of_week, day_of_month, month_of_year,
                    start_date, end_date, max_occurrences, time_of_day, time_zone, status, next_run_at, last_run_at,
                    occurrences_run, consecutive_failures, pause_reason, created_by, created_by_email, created_at,
                    updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class, s.organizationId(), s.name(), t.amount(), t.currency(), t.method().name(),
                t.providerCode(), t.customerRef(), t.description(), t.country(), r.frequency().name(),
                r.dayOfWeek() == null ? null : r.dayOfWeek().getValue(), r.dayOfMonth(),
                r.monthOfYear() == null ? null : r.monthOfYear().getValue(), Date.valueOf(r.startDate()),
                r.endDate() == null ? null : Date.valueOf(r.endDate()), s.maxOccurrences(),
                Time.valueOf(r.timeOfDay()), r.zone().getId(), s.status().name(), ts(s.nextRunAt()),
                ts(s.lastRunAt()), s.occurrencesRun(), s.consecutiveFailures(), s.pauseReason(), s.createdBy(),
                s.createdByEmail(), ts(s.createdAt()), ts(s.updatedAt()));
        return findById(s.organizationId(), id).orElseThrow();
    }

    @Override
    public PaymentSchedule update(PaymentSchedule s) {
        int rows = jdbc.update("""
                UPDATE payment_schedules SET status = ?, next_run_at = ?, last_run_at = ?, occurrences_run = ?,
                       consecutive_failures = ?, pause_reason = ?, updated_at = ?, version = version + 1
                WHERE organization_id = ? AND id = ? AND version = ?
                """, s.status().name(), ts(s.nextRunAt()), ts(s.lastRunAt()), s.occurrencesRun(),
                s.consecutiveFailures(), s.pauseReason(), ts(s.updatedAt()), s.organizationId(), s.id(), s.version());
        if (rows != 1) {
            throw new OptimisticLockingFailureException("Schedule " + s.id() + " was modified concurrently");
        }
        return findById(s.organizationId(), s.id()).orElseThrow();
    }

    @Override
    public Optional<PaymentSchedule> findById(long organizationId, long id) {
        return jdbc.query("SELECT * FROM payment_schedules WHERE organization_id = ? AND id = ?", SCHEDULE,
                organizationId, id).stream().findFirst();
    }

    @Override
    public Optional<PaymentSchedule> lockById(long organizationId, long id) {
        return jdbc.query("SELECT * FROM payment_schedules WHERE organization_id = ? AND id = ? FOR UPDATE",
                SCHEDULE, organizationId, id).stream().findFirst();
    }

    @Override
    public Optional<PaymentSchedule> claimDue(Instant now) {
        return jdbc.query("""
                SELECT * FROM payment_schedules
                WHERE status = 'ACTIVE' AND next_run_at <= ?
                ORDER BY next_run_at, id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """, SCHEDULE, ts(now)).stream().findFirst();
    }

    @Override
    public PageResult<PaymentSchedule> search(long organizationId, ScheduleStatus status, PageQuery page) {
        String filter = status == null ? "" : " AND status = '" + status.name() + "'";
        Long total = jdbc.queryForObject("SELECT count(*) FROM payment_schedules WHERE organization_id = ?" + filter,
                Long.class, organizationId);
        // Live schedules first, soonest next run first; finished ones after, newest first.
        List<PaymentSchedule> items = jdbc.query("SELECT * FROM payment_schedules WHERE organization_id = ?" + filter
                        + " ORDER BY next_run_at ASC NULLS LAST, created_at DESC, id DESC LIMIT ? OFFSET ?", SCHEDULE,
                organizationId, page.size(), (long) page.page() * page.size());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public Optional<ScheduleRun> insertRunIfAbsent(ScheduleRun run) {
        return jdbc.query("""
                INSERT INTO payment_schedule_runs (organization_id, schedule_id, occurrence_at, status, trigger_type,
                                                   payment_reference, error, created_at, finished_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (schedule_id, occurrence_at) DO NOTHING
                RETURNING *
                """, RUN, run.organizationId(), run.scheduleId(), ts(run.occurrenceAt()), run.status().name(),
                run.trigger().name(), run.paymentReference(), run.error(), ts(run.createdAt()),
                ts(run.finishedAt())).stream().findFirst();
    }

    @Override
    public ScheduleRun updateRun(ScheduleRun run) {
        return jdbc.query("""
                UPDATE payment_schedule_runs SET status = ?, payment_reference = ?, error = ?, finished_at = ?
                WHERE organization_id = ? AND id = ?
                RETURNING *
                """, RUN, run.status().name(), run.paymentReference(), run.error(), ts(run.finishedAt()),
                run.organizationId(), run.id()).stream().findFirst().orElseThrow();
    }

    @Override
    public PageResult<ScheduleRun> runs(long organizationId, long scheduleId, PageQuery page) {
        Long total = jdbc.queryForObject(
                "SELECT count(*) FROM payment_schedule_runs WHERE organization_id = ? AND schedule_id = ?",
                Long.class, organizationId, scheduleId);
        List<ScheduleRun> items = jdbc.query("""
                SELECT * FROM payment_schedule_runs WHERE organization_id = ? AND schedule_id = ?
                ORDER BY occurrence_at DESC, id DESC LIMIT ? OFFSET ?
                """, RUN, organizationId, scheduleId, page.size(), (long) page.page() * page.size());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Timestamp ts(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }
}
