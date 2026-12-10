package com.payops.payout.adapter.input.scheduler;

import com.payops.payout.application.port.input.BankRailUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Sends pain.001 files and reads pain.002 status reports (bank-h2h rail only). */
@Slf4j
@Component
@ConditionalOnProperty(name = "payops.payouts.rail", havingValue = "bank-h2h")
@RequiredArgsConstructor
class BankRailJob {

    private final BankRailUseCase rail;

    @Scheduled(fixedDelayString = "${payops.payouts.bank.interval:PT1M}", initialDelayString = "PT30S")
    @SchedulerLock(name = "payout-bank-rail", lockAtMostFor = "PT10M")
    void run() {
        int sent = rail.exportFiles();
        int read = rail.importStatusReports();
        if (sent + read > 0) {
            log.info("Bank rail: {} payment file(s) sent, {} status report(s) read", sent, read);
        }
    }
}
