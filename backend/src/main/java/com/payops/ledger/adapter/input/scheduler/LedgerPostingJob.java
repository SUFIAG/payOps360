package com.payops.ledger.adapter.input.scheduler;

import com.payops.ledger.application.port.input.LedgerPostingUseCase;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * Posts journal entries for changed payments, refunds and payout items. Rows changed in the last
 * {@code settle-lag} are left for the next run, so a transaction that set updated_at before it
 * committed is not skipped by the keyset cursor. One instance at a time (ShedLock).
 */
@Slf4j
@Component
class LedgerPostingJob {

    private final LedgerPostingUseCase posting;
    private final Clock clock;
    private final Duration settleLag;
    private final Counter posted;

    LedgerPostingJob(LedgerPostingUseCase posting, Clock clock, MeterRegistry meters,
                     @Value("${payops.ledger.settle-lag:PT1M}") Duration settleLag) {
        this.posting = posting;
        this.clock = clock;
        this.settleLag = settleLag;
        this.posted = meters.counter("payops.ledger.entries.posted");
    }

    @Scheduled(fixedDelayString = "${payops.ledger.post-interval:PT30S}", initialDelayString = "PT40S")
    @SchedulerLock(name = "ledger-posting", lockAtMostFor = "PT10M")
    void post() {
        int count = posting.postPending(clock.instant().minus(settleLag));
        posted.increment(count);
        if (count > 0) {
            log.info("Ledger: {} entr{} posted", count, count == 1 ? "y" : "ies");
        }
    }
}
