package com.payops.billing.adapter.input.scheduler;

import com.payops.billing.application.port.input.ZatcaUseCase;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Signs new invoices in issue order and clears or reports them (no-op until the EGS unit is onboarded). */
@Component
@RequiredArgsConstructor
class ZatcaJob {

    private final ZatcaUseCase zatca;

    @Scheduled(fixedDelayString = "${payops.zatca.interval:PT1M}", initialDelayString = "PT45S")
    @SchedulerLock(name = "zatca-phase2", lockAtMostFor = "PT10M")
    void run() {
        zatca.signPending();
        zatca.submitDue();
    }
}
