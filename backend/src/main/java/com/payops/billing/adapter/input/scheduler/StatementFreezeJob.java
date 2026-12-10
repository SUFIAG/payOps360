package com.payops.billing.adapter.input.scheduler;

import com.payops.billing.application.port.input.StatementFreezeUseCase;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Freezes the previous month's usage statement of every organisation. Runs hourly rather
 * than once a month: each tenant's month closes at midnight in its own time zone, and an
 * already frozen month is skipped, so extra runs cost one indexed lookup per tenant.
 */
@Slf4j
@Component
class StatementFreezeJob {

    private final StatementFreezeUseCase statements;
    private final Counter frozen;

    StatementFreezeJob(StatementFreezeUseCase statements, MeterRegistry meters) {
        this.statements = statements;
        this.frozen = meters.counter("payops.billing.statements.frozen");
    }

    @Scheduled(cron = "${payops.billing.freeze-cron:0 20 * * * *}", zone = "UTC")
    @SchedulerLock(name = "billing-statement-freeze", lockAtMostFor = "PT30M")
    void freeze() {
        int count = statements.freezeClosedMonths();
        frozen.increment(count);
        if (count > 0) {
            log.info("Billing: {} monthly statement(s) frozen", count);
        }
    }
}
