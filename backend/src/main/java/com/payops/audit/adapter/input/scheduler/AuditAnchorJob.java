package com.payops.audit.adapter.input.scheduler;

import com.payops.audit.application.port.input.AuditAnchoringUseCase;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Anchors the audit chains outside the database on a schedule (default: hourly), on one
 * instance at a time. Counts {@code payops.audit.anchor{outcome=written|failed}}; the
 * {@code audit-anchor-failed} alarm watches the failures.
 */
@Slf4j
@Component
class AuditAnchorJob {

    private final AuditAnchoringUseCase anchoring;
    private final Counter written;
    private final Counter failed;

    AuditAnchorJob(AuditAnchoringUseCase anchoring, MeterRegistry meters) {
        this.anchoring = anchoring;
        this.written = meters.counter("payops.audit.anchor", "outcome", "written");
        this.failed = meters.counter("payops.audit.anchor", "outcome", "failed");
    }

    @Scheduled(cron = "${payops.audit.anchor.cron:0 5 * * * *}", zone = "UTC")
    @SchedulerLock(name = "audit-anchor", lockAtMostFor = "PT30M")
    void anchor() {
        try {
            int count = anchoring.anchorChainHeads();
            written.increment(count);
            if (count > 0) {
                log.info("Audit anchoring: {} chain head(s) written", count);
            }
        } catch (RuntimeException e) {
            failed.increment();
            log.error("Audit anchoring failed", e);
        }
    }
}
