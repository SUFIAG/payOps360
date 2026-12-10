package com.payops.reconciliation.adapter.output.queue;

import com.payops.reconciliation.application.port.input.ReconciliationProcessingUseCase;
import com.payops.reconciliation.application.port.output.MatchingQueue;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Durable matching queue on PostgreSQL ({@code recon_jobs}).
 * <ul>
 *     <li>{@link #submit} inserts the job in the caller's transaction: the job exists exactly
 *         when the settlement batch is committed, and survives restarts and deploys.</li>
 *     <li>Every instance polls and claims due jobs with {@code FOR UPDATE SKIP LOCKED}, so
 *         instances share the work without a leader and never run one job twice at once.</li>
 *     <li>A claim holds a lease. A job whose worker died is claimed again once the lease
 *         expires. {@code processBatch} is idempotent and resumes where it stopped.</li>
 *     <li>An unexpected error retries with exponential backoff (1, 2, 4, 8 minutes) and the job
 *         is marked FAILED after {@code max_attempts}. Business failures (bad provider, etc.)
 *         are recorded on the batch by the matching engine and end the job normally.</li>
 * </ul>
 */
@Slf4j
@Component
class JdbcMatchingQueue implements MatchingQueue {

    static final Duration LEASE = Duration.ofMinutes(30);

    record Job(long id, long organizationId, long batchId, int attempts, int maxAttempts) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectProvider<ReconciliationProcessingUseCase> processing;
    private final MeterRegistry meters;
    private final String workerId;
    private final Semaphore capacity;
    private final ExecutorService workers;

    JdbcMatchingQueue(JdbcTemplate jdbc, ObjectProvider<ReconciliationProcessingUseCase> processing,
                      MeterRegistry meters,
                      @Value("${payops.reconciliation.workers-per-instance:2}") int workersPerInstance) {
        this.jdbc = jdbc;
        this.processing = processing;
        this.meters = meters;
        // Registered at zero so the alarm on "failed" sees its first increment (see JdbcAuditRepository).
        for (String outcome : new String[]{"done", "retried", "failed"}) {
            meters.counter("payops.recon.jobs", "outcome", outcome);
        }
        this.workerId = hostName() + "/" + UUID.randomUUID().toString().substring(0, 8);
        this.capacity = new Semaphore(workersPerInstance);
        AtomicInteger counter = new AtomicInteger();
        this.workers = Executors.newFixedThreadPool(Math.max(1, workersPerInstance), r -> {
            Thread t = new Thread(r, "recon-matching-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void submit(long organizationId, long batchId) {
        jdbc.update("""
                INSERT INTO recon_jobs (organization_id, batch_id) VALUES (?, ?)
                ON CONFLICT (batch_id) WHERE status IN ('QUEUED', 'RUNNING') DO NOTHING
                """, organizationId, batchId);
    }

    /** Claims as many due jobs as this instance has free workers. */
    @Scheduled(fixedDelayString = "${payops.reconciliation.poll-interval:PT2S}", initialDelayString = "PT10S")
    void poll() {
        while (capacity.tryAcquire()) {
            Job job = claim();
            if (job == null) {
                capacity.release();
                return;
            }
            try {
                workers.execute(() -> {
                    try {
                        run(job);
                    } finally {
                        capacity.release();
                    }
                });
            } catch (RuntimeException e) {
                capacity.release();
                // Shutting down: the lease expires and another instance takes the job.
                return;
            }
        }
    }

    Job claim() {
        List<Job> claimed = jdbc.query("""
                UPDATE recon_jobs SET status = 'RUNNING', attempts = attempts + 1, locked_by = ?,
                       locked_until = now() + make_interval(secs => ?), updated_at = now()
                WHERE id = (SELECT id FROM recon_jobs
                            WHERE (status = 'QUEUED' AND run_after <= now())
                               OR (status = 'RUNNING' AND locked_until < now())
                            ORDER BY run_after, id
                            LIMIT 1
                            FOR UPDATE SKIP LOCKED)
                RETURNING id, organization_id, batch_id, attempts, max_attempts
                """, (rs, i) -> new Job(rs.getLong("id"), rs.getLong("organization_id"), rs.getLong("batch_id"),
                rs.getInt("attempts"), rs.getInt("max_attempts")), workerId, LEASE.toSeconds());
        return claimed.isEmpty() ? null : claimed.get(0);
    }

    void run(Job job) {
        try {
            processing.getObject().processBatch(job.organizationId(), job.batchId());
            jdbc.update("UPDATE recon_jobs SET status = 'DONE', locked_by = NULL, locked_until = NULL, "
                    + "updated_at = now() WHERE id = ? AND locked_by = ?", job.id(), workerId);
            meters.counter("payops.recon.jobs", "outcome", "done").increment();
        } catch (RuntimeException e) {
            boolean finalAttempt = job.attempts() >= job.maxAttempts();
            String error = (e.getClass().getSimpleName() + ": " + e.getMessage());
            log.error("Matching job {} for batch {} failed (attempt {}/{})", job.id(), job.batchId(),
                    job.attempts(), job.maxAttempts(), e);
            jdbc.update("""
                    UPDATE recon_jobs SET status = ?, locked_by = NULL, locked_until = NULL, last_error = ?,
                           run_after = now() + make_interval(mins => ?), updated_at = now()
                    WHERE id = ? AND locked_by = ?
                    """, finalAttempt ? "FAILED" : "QUEUED", error.length() > 500 ? error.substring(0, 500) : error,
                    1 << Math.min(job.attempts() - 1, 10), job.id(), workerId);
            meters.counter("payops.recon.jobs", "outcome", finalAttempt ? "failed" : "retried").increment();
        }
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        workers.shutdown();
        workers.awaitTermination(10, TimeUnit.SECONDS);
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown";
        }
    }
}
