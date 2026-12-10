package com.payops.aml.application.port.input;

import java.time.Instant;

/**
 * Asynchronous transaction monitoring. A scheduled scan walks payments in change order
 * ({@code updated_at, id}) from a persisted watermark, so payment ingestion and every status
 * change are evaluated exactly once per payment and rule even across restarts; alerts are
 * idempotent per payment and rule.
 */
public interface AmlMonitoringUseCase {

    /**
     * Evaluates every payment changed since the watermark and up to {@code eligibleUntil}, in
     * batches. The scheduler passes "now minus a safety lag" so transactions that committed late
     * are not skipped.
     */
    ScanResult scan(Instant eligibleUntil);

    /** @param failed payments whose evaluation threw; logged and skipped */
    record ScanResult(int scanned, int alertsRaised, int casesOpened, int failed) {
    }
}
