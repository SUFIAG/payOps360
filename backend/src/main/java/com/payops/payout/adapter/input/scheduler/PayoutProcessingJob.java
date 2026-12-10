package com.payops.payout.adapter.input.scheduler;

import com.payops.payout.application.port.input.PayoutProcessingUseCase;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Sends approved payout items to the payout provider. One instance at a time (ShedLock). */
@Slf4j
@Component
class PayoutProcessingJob {

    private final PayoutProcessingUseCase processing;
    private final Counter sent;

    PayoutProcessingJob(PayoutProcessingUseCase processing, MeterRegistry meters) {
        this.processing = processing;
        this.sent = meters.counter("payops.payouts.items.sent");
    }

    @Scheduled(fixedDelayString = "${payops.payouts.process-interval:PT10S}", initialDelayString = "PT20S")
    @SchedulerLock(name = "payout-processor", lockAtMostFor = "PT5M")
    void process() {
        int count = processing.processDue();
        sent.increment(count);
        if (count > 0) {
            log.info("Payouts: {} item(s) sent", count);
        }
    }
}
