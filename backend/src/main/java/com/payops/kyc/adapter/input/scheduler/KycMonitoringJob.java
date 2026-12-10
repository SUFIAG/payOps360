package com.payops.kyc.adapter.input.scheduler;

import com.payops.kyc.application.port.input.KycMonitoringUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Ongoing due diligence: expire profiles past their review date and re-screen against fresh lists. */
@Slf4j
@Component
@RequiredArgsConstructor
class KycMonitoringJob {

    private final KycMonitoringUseCase monitoring;

    @Scheduled(cron = "${payops.kyc.monitor-cron:0 30 3 * * *}", zone = "UTC")
    @SchedulerLock(name = "kyc-monitoring", lockAtMostFor = "PT30M")
    void run() {
        int expired = monitoring.expireDue();
        int rescreened = 0;
        int batch;
        do {
            batch = monitoring.rescreenStale(500);
            rescreened += batch;
        } while (batch == 500 && rescreened < 50_000);
        log.info("KYC monitoring: {} expired, {} re-screened", expired, rescreened);
    }
}
