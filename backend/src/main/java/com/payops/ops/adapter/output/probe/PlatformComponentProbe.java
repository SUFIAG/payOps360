package com.payops.ops.adapter.output.probe;

import com.payops.ops.application.port.output.ComponentProbe;
import com.payops.ops.domain.ComponentStatus;
import com.payops.ops.domain.ProbeResult;
import com.payops.ops.domain.StatusComponent;
import com.payops.shared.adapter.persistence.TenantScope;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Health checks behind the status page. They use the signals the CloudWatch alarms use
 * (docs/runbooks), measured inside this API instance:
 * <ul>
 *     <li>API: share of 5xx responses since the previous check ({@code http.server.requests});</li>
 *     <li>Database: {@code SELECT 1} round trip and connection-pool waits ({@code hikaricp.connections.pending});</li>
 *     <li>Redis: PING, and rate-limit fallbacks since the previous check ({@code payops.ratelimit.fallback});</li>
 *     <li>Background jobs: failed, overdue and stuck reconciliation jobs;</li>
 *     <li>Outbound e-mail: overdue and failed messages in the e-mail outbox;</li>
 *     <li>Provider webhooks: share of FAILED inbound events in the last hour.</li>
 * </ul>
 * The checks read across all tenants (aggregates only, nothing tenant-specific leaves this
 * class), so they run on a dedicated thread with the system row-level-security scope; the
 * public request thread itself has no tenant scope. A check that hangs is cut off after
 * {@link #TIMEOUT} and reported as degraded.
 */
@Slf4j
@Component
class PlatformComponentProbe implements ComponentProbe {

    static final Duration TIMEOUT = Duration.ofSeconds(5);
    /** Deltas against a previous sample older than this are not judged (no recent baseline). */
    private static final Duration MAX_SAMPLE_AGE = Duration.ofMinutes(5);
    private static final long SLOW_QUERY_MILLIS = 1_000;

    private final JdbcTemplate jdbc;
    private final ObjectProvider<StringRedisTemplate> redis;
    private final boolean redisEnabled;
    private final MeterRegistry meters;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "status-probe");
        thread.setDaemon(true);
        return thread;
    });

    private record Sample(long at, double total, double errors, double fallbacks) {
    }

    private volatile Sample previous;

    PlatformComponentProbe(JdbcTemplate jdbc, ObjectProvider<StringRedisTemplate> redis,
                           @Value("${payops.redis.enabled:false}") boolean redisEnabled, MeterRegistry meters,
                           Clock clock) {
        this.jdbc = jdbc;
        this.redis = redis;
        this.redisEnabled = redisEnabled;
        this.meters = meters;
        this.clock = clock;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    @Override
    public List<ProbeResult> probeAll() {
        Future<List<ProbeResult>> future = executor.submit(() -> {
            TenantScope.system();
            try {
                return runChecks();
            } finally {
                TenantScope.clear();
            }
        });
        try {
            return future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return unknown("interrupted");
        } catch (Exception e) {
            future.cancel(true);
            log.warn("Status probes did not finish: {}", e.toString());
            return unknown("checks timed out");
        }
    }

    private static List<ProbeResult> unknown(String why) {
        List<ProbeResult> results = new ArrayList<>();
        for (StatusComponent c : StatusComponent.values()) {
            results.add(new ProbeResult(c, ComponentStatus.DEGRADED, why));
        }
        return results;
    }

    private List<ProbeResult> runChecks() {
        List<ProbeResult> results = new ArrayList<>();
        ProbeResult database = database();
        boolean dbUp = database.status() != ComponentStatus.MAJOR_OUTAGE;
        Sample sample = sample();
        Sample before = previous;
        previous = sample;
        boolean judgeDeltas = before != null && sample.at() - before.at() <= MAX_SAMPLE_AGE.toMillis();

        results.add(dbUp ? api(sample, before, judgeDeltas)
                : new ProbeResult(StatusComponent.API, ComponentStatus.MAJOR_OUTAGE, "database unavailable"));
        results.add(database);
        results.add(redis(sample, before, judgeDeltas));
        results.add(dbUp ? guarded(StatusComponent.BACKGROUND_JOBS, this::backgroundJobs)
                : new ProbeResult(StatusComponent.BACKGROUND_JOBS, ComponentStatus.PARTIAL_OUTAGE, "database unavailable"));
        results.add(dbUp ? guarded(StatusComponent.OUTBOUND_EMAIL, this::email)
                : new ProbeResult(StatusComponent.OUTBOUND_EMAIL, ComponentStatus.PARTIAL_OUTAGE, "database unavailable"));
        results.add(dbUp ? guarded(StatusComponent.PROVIDER_WEBHOOKS, this::webhooks)
                : new ProbeResult(StatusComponent.PROVIDER_WEBHOOKS, ComponentStatus.PARTIAL_OUTAGE, "database unavailable"));
        return results;
    }

    private interface Check {
        ProbeResult run();
    }

    private static ProbeResult guarded(StatusComponent component, Check check) {
        try {
            return check.run();
        } catch (RuntimeException e) {
            log.warn("Status check {} failed: {}", component, e.toString());
            return new ProbeResult(component, ComponentStatus.DEGRADED, "check failed");
        }
    }

    // ------------------------------------------------------------------ checks

    private ProbeResult database() {
        long started = System.nanoTime();
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
        } catch (RuntimeException e) {
            log.warn("Status check DATABASE failed: {}", e.toString());
            return new ProbeResult(StatusComponent.DATABASE, ComponentStatus.MAJOR_OUTAGE, "unreachable");
        }
        long millis = (System.nanoTime() - started) / 1_000_000;
        double pending = meters.find("hikaricp.connections.pending").gauges().stream().mapToDouble(Gauge::value).sum();
        String detail = "query " + millis + " ms, pool waits " + (long) pending;
        if (millis > SLOW_QUERY_MILLIS || pending >= 10) {
            return new ProbeResult(StatusComponent.DATABASE, ComponentStatus.DEGRADED, detail);
        }
        return ProbeResult.ok(StatusComponent.DATABASE, detail);
    }

    private ProbeResult api(Sample now, Sample before, boolean judge) {
        if (!judge) {
            return ProbeResult.ok(StatusComponent.API, "baseline taken");
        }
        double total = now.total() - before.total();
        double errors = now.errors() - before.errors();
        String detail = (long) errors + " of " + (long) total + " requests failed (5xx)";
        if (total >= 20) {
            double share = errors / total;
            if (share >= 0.25) {
                return new ProbeResult(StatusComponent.API, ComponentStatus.PARTIAL_OUTAGE, detail);
            }
            if (share >= 0.05) {
                return new ProbeResult(StatusComponent.API, ComponentStatus.DEGRADED, detail);
            }
        }
        return ProbeResult.ok(StatusComponent.API, detail);
    }

    private ProbeResult redis(Sample now, Sample before, boolean judge) {
        if (!redisEnabled) {
            return ProbeResult.ok(StatusComponent.REDIS, "not used (single instance, in-memory limits)");
        }
        StringRedisTemplate template = redis.getIfAvailable();
        if (template == null) {
            return new ProbeResult(StatusComponent.REDIS, ComponentStatus.DEGRADED, "no Redis client");
        }
        try {
            template.execute((RedisCallback<String>) connection -> connection.ping());
        } catch (RuntimeException e) {
            log.warn("Status check REDIS failed: {}", e.toString());
            // Rate limits fall back to per-instance budgets: the platform keeps serving.
            return new ProbeResult(StatusComponent.REDIS, ComponentStatus.DEGRADED, "unreachable, local fallback");
        }
        if (judge && now.fallbacks() - before.fallbacks() > 0) {
            return new ProbeResult(StatusComponent.REDIS, ComponentStatus.DEGRADED,
                    (long) (now.fallbacks() - before.fallbacks()) + " rate-limit fallbacks since last check");
        }
        return ProbeResult.ok(StatusComponent.REDIS, "ping ok");
    }

    private ProbeResult backgroundJobs() {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE status = 'FAILED' AND updated_at > now() - interval '1 hour') AS failed,
                       count(*) FILTER (WHERE status = 'QUEUED' AND run_after < now() - interval '10 minutes') AS overdue,
                       count(*) FILTER (WHERE status = 'RUNNING' AND locked_until < now() - interval '5 minutes') AS stuck
                FROM recon_jobs
                WHERE status IN ('FAILED', 'QUEUED', 'RUNNING')
                """);
        long failed = number(row.get("failed"));
        long overdue = number(row.get("overdue"));
        long stuck = number(row.get("stuck"));
        String detail = failed + " failed (1 h), " + overdue + " overdue, " + stuck + " stuck";
        if (overdue >= 50 || stuck >= 5) {
            return new ProbeResult(StatusComponent.BACKGROUND_JOBS, ComponentStatus.PARTIAL_OUTAGE, detail);
        }
        if (failed > 0 || overdue > 0 || stuck > 0) {
            return new ProbeResult(StatusComponent.BACKGROUND_JOBS, ComponentStatus.DEGRADED, detail);
        }
        return ProbeResult.ok(StatusComponent.BACKGROUND_JOBS, detail);
    }

    private ProbeResult email() {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE status = 'PENDING' AND next_attempt_at < now() - interval '15 minutes') AS overdue,
                       count(*) FILTER (WHERE status = 'FAILED' AND created_at > now() - interval '1 hour') AS failed,
                       count(*) FILTER (WHERE status IN ('SENT', 'LOGGED') AND sent_at > now() - interval '1 hour') AS sent
                FROM email_outbox
                WHERE created_at > now() - interval '1 day'
                """);
        long overdue = number(row.get("overdue"));
        long failed = number(row.get("failed"));
        long sent = number(row.get("sent"));
        String detail = sent + " sent, " + failed + " failed (1 h), " + overdue + " overdue";
        if (failed >= 10 && failed > sent) {
            return new ProbeResult(StatusComponent.OUTBOUND_EMAIL, ComponentStatus.PARTIAL_OUTAGE, detail);
        }
        if (failed > 0 || overdue > 0) {
            return new ProbeResult(StatusComponent.OUTBOUND_EMAIL, ComponentStatus.DEGRADED, detail);
        }
        return ProbeResult.ok(StatusComponent.OUTBOUND_EMAIL, detail);
    }

    private ProbeResult webhooks() {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT count(*) AS total, count(*) FILTER (WHERE status = 'FAILED') AS failed
                FROM inbound_webhook_events
                WHERE received_at > now() - interval '1 hour'
                """);
        long total = number(row.get("total"));
        long failed = number(row.get("failed"));
        String detail = failed + " of " + total + " events failed (1 h)";
        if (total >= 10 && failed * 2 >= total) {
            return new ProbeResult(StatusComponent.PROVIDER_WEBHOOKS, ComponentStatus.PARTIAL_OUTAGE, detail);
        }
        if (failed >= 3 && failed * 10 >= total) {
            return new ProbeResult(StatusComponent.PROVIDER_WEBHOOKS, ComponentStatus.DEGRADED, detail);
        }
        return ProbeResult.ok(StatusComponent.PROVIDER_WEBHOOKS, detail);
    }

    // ------------------------------------------------------------------ metrics

    private Sample sample() {
        double total = 0;
        double errors = 0;
        for (Timer timer : meters.find("http.server.requests").timers()) {
            total += timer.count();
            if ("SERVER_ERROR".equals(timer.getId().getTag("outcome"))) {
                errors += timer.count();
            }
        }
        double fallbacks = meters.find("payops.ratelimit.fallback").counters().stream()
                .mapToDouble(Counter::count).sum();
        return new Sample(clock.millis(), total, errors, fallbacks);
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }
}
