package com.payops.billing.adapter.input.scheduler;

import com.payops.billing.application.port.input.InvoiceIssuanceUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Issues invoices for statements frozen by StatementFreezeJob (which runs at :20). */
@Slf4j
@Component
@RequiredArgsConstructor
class InvoiceIssueJob {

    private final InvoiceIssuanceUseCase issuance;

    @Scheduled(cron = "${payops.billing.invoice-cron:0 35 * * * *}", zone = "UTC")
    @SchedulerLock(name = "invoice-issue", lockAtMostFor = "PT20M")
    void issue() {
        int issued = issuance.issuePending();
        if (issued > 0) {
            log.info("Invoicing: {} invoice(s) issued", issued);
        }
    }
}
