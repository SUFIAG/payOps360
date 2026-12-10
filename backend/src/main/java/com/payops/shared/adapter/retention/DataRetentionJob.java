package com.payops.shared.adapter.retention;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Data retention and partition upkeep (roadmap Phase 2). Runs daily on one instance (ShedLock).
 * <ol>
 *     <li>Creates the monthly partitions of the next {@value #MONTHS_AHEAD} months.</li>
 *     <li>Drops whole monthly partitions older than their retention: instant, no table bloat.</li>
 *     <li>Deletes old rows of non-partitioned tables in small batches, children before parents.</li>
 * </ol>
 * Retention classes:
 * <ul>
 *     <li><b>operational</b> ({@code payops.operations.retention-days}, default 365): payments and
 *         their events, settlement data, provider health, AI usage. Payments still referenced by an
 *         open reconciliation exception are kept until the exception is closed.</li>
 *     <li><b>security logs</b> ({@code payops.retention.security-log-days}, default 90): login attempts.</li>
 *     <li><b>housekeeping</b> ({@code payops.retention.housekeeping-days}, default 30): ended sessions,
 *         used or expired tokens, delivered e-mail and notifications, finished queue jobs.</li>
 * </ul>
 * {@code audit_logs} is never purged here: it is the compliance record (PCI DSS 10.5.1 asks for
 * at least one year; most regulators expect longer). Archive it outside the database if needed.
 */
@Slf4j
@Component
public class DataRetentionJob {

    static final int MONTHS_AHEAD = 3;
    private static final int BATCH = 5_000;
    private static final Pattern MONTH_PARTITION = Pattern.compile("^([a-z_]+)_y(\\d{4})m(\\d{2})$");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;
    private final Clock clock;
    private final Duration operational;
    private final Duration securityLogs;
    private final Duration housekeeping;

    public DataRetentionJob(JdbcTemplate jdbc, TransactionTemplate transactions, MeterRegistry meters, Clock clock,
                            @Value("${payops.operations.retention-days:365}") int operationalDays,
                            @Value("${payops.retention.security-log-days:90}") int securityLogDays,
                            @Value("${payops.retention.housekeeping-days:30}") int housekeepingDays) {
        if (operationalDays < 30 || securityLogDays < 30 || housekeepingDays < 1) {
            throw new IllegalStateException("Retention periods are too short: operational and security logs need "
                    + "at least 30 days, housekeeping at least 1 day");
        }
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.meters = meters;
        this.clock = clock;
        this.operational = Duration.ofDays(operationalDays);
        this.securityLogs = Duration.ofDays(securityLogDays);
        this.housekeeping = Duration.ofDays(housekeepingDays);
    }

    /** Partitioned table to its retention period. */
    Map<String, Duration> partitionedTables() {
        Map<String, Duration> tables = new LinkedHashMap<>();
        tables.put("payment_events", operational);
        tables.put("provider_health_snapshots", operational);
        tables.put("ai_interactions", operational);
        tables.put("login_attempts", securityLogs);
        return tables;
    }

    /** Makes sure next months' partitions exist even if the nightly run was missed. */
    @EventListener(ApplicationReadyEvent.class)
    void onStartup() {
        try {
            ensurePartitions();
        } catch (RuntimeException e) {
            log.warn("Could not create upcoming partitions at startup: {}", e.getMessage());
        }
    }

    @Scheduled(cron = "${payops.retention.cron:0 30 2 * * *}", zone = "UTC")
    @SchedulerLock(name = "data-retention", lockAtMostFor = "PT2H")
    public void run() {
        ensurePartitions();
        dropExpiredPartitions();
        purgeRows();
        checkDefaultPartitions();
    }

    void ensurePartitions() {
        LocalDate month = LocalDate.now(clock).withDayOfMonth(1);
        for (String table : partitionedTables().keySet()) {
            for (int i = 0; i <= MONTHS_AHEAD; i++) {
                jdbc.queryForObject("SELECT payops_create_month_partition(?, ?)", String.class,
                        table, month.plusMonths(i));
            }
        }
    }

    void dropExpiredPartitions() {
        Instant now = clock.instant();
        partitionedTables().forEach((table, keep) -> {
            LocalDate cutoff = LocalDate.ofInstant(now.minus(keep), ZoneOffset.UTC);
            for (String partition : partitionsOf(table)) {
                Matcher m = MONTH_PARTITION.matcher(partition);
                if (!m.matches() || !m.group(1).equals(table)) {
                    continue;
                }
                LocalDate end = LocalDate.of(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), 1).plusMonths(1);
                if (!end.isAfter(cutoff)) {
                    transactions.executeWithoutResult(status -> {
                        // Dropping a partition briefly locks the parent: give up rather than queue behind traffic.
                        jdbc.execute("SET LOCAL lock_timeout = '5s'");
                        // The runtime role does not own the table; a vetted SECURITY DEFINER function drops it.
                        jdbc.queryForObject("SELECT payops_drop_month_partition(?, ?)::text", String.class,
                                table, partition);
                    });
                    meters.counter("payops.retention.partitions.dropped", "table", table).increment();
                    log.info("Retention: dropped partition {}", partition);
                }
            }
        });
    }

    void purgeRows() {
        Timestamp operationalCutoff = cutoff(operational);
        Timestamp housekeepingCutoff = cutoff(housekeeping);

        // Reconciliation: jobs, then closed batches (cascades lines and their exceptions), then
        // closed exceptions without a batch, then payments nothing references any more.
        purge("recon_jobs", "status IN ('DONE', 'FAILED') AND updated_at < ?", housekeepingCutoff);
        purge("recon_jobs", "batch_id IN (SELECT id FROM settlement_batches WHERE created_at < ? "
                + "AND status IN ('COMPLETED', 'FAILED'))", operationalCutoff);
        purge("settlement_batches", "created_at < ? AND status IN ('COMPLETED', 'FAILED') "
                + "AND NOT EXISTS (SELECT 1 FROM reconciliation_exceptions e WHERE e.batch_id = settlement_batches.id "
                + "AND e.status IN ('OPEN', 'INVESTIGATING')) "
                + "AND NOT EXISTS (SELECT 1 FROM recon_jobs j WHERE j.batch_id = settlement_batches.id)",
                operationalCutoff);
        purge("reconciliation_exceptions", "created_at < ? AND status IN ('RESOLVED', 'WRITTEN_OFF')",
                operationalCutoff);
        purge("payments", "created_at < ? "
                + "AND NOT EXISTS (SELECT 1 FROM settlement_lines l WHERE l.payment_id = payments.id) "
                + "AND NOT EXISTS (SELECT 1 FROM reconciliation_exceptions e WHERE e.payment_id = payments.id)",
                operationalCutoff);

        // Housekeeping.
        purge("user_sessions", "(expires_at < ? OR revoked_at < ?)", housekeepingCutoff, housekeepingCutoff);
        purge("user_action_tokens", "expires_at < ?", housekeepingCutoff);
        purge("email_outbox", "status IN ('SENT', 'FAILED', 'LOGGED') AND created_at < ?", housekeepingCutoff);
        purge("notification_deliveries", "status IN ('SENT', 'FAILED') AND created_at < ?", housekeepingCutoff);
        purge("notification_dedup", "last_sent_at < ?", housekeepingCutoff);
    }

    /** Rows in a DEFAULT partition mean a month partition was missing when they arrived. */
    void checkDefaultPartitions() {
        for (String table : partitionedTables().keySet()) {
            Long rows = jdbc.queryForObject("SELECT count(*) FROM " + table + "_default", Long.class);
            if (rows != null && rows > 0) {
                log.warn("Retention: {} rows landed in {}_default; they are never dropped automatically", rows, table);
            }
        }
    }

    private void purge(String table, String condition, Object... args) {
        long total = 0;
        // ctid works for every plain table, whatever its key; short batches keep locks and WAL small.
        String sql = "DELETE FROM " + table + " WHERE ctid = ANY(ARRAY(SELECT ctid FROM " + table + " WHERE "
                + condition + " LIMIT " + BATCH + "))";
        while (true) {
            int deleted = jdbc.update(sql, args);
            total += deleted;
            if (deleted < BATCH) {
                break;
            }
        }
        if (total > 0) {
            meters.counter("payops.retention.rows.deleted", "table", table).increment(total);
            log.info("Retention: deleted {} row(s) from {}", total, table);
        }
    }

    private List<String> partitionsOf(String table) {
        return jdbc.queryForList("""
                SELECT c.relname FROM pg_inherits i
                JOIN pg_class c ON c.oid = i.inhrelid
                JOIN pg_class p ON p.oid = i.inhparent
                WHERE p.relname = ? ORDER BY c.relname
                """, String.class, table);
    }

    private Timestamp cutoff(Duration keep) {
        return Timestamp.from(clock.instant().minus(keep));
    }
}
