package com.payops.schedule.adapter.input.scheduler;

import com.payops.schedule.application.port.input.ScheduleRunnerUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls for due scheduled payments. ShedLock keeps one replica polling at a time; the runner's
 * {@code FOR UPDATE SKIP LOCKED} claim and the per-occurrence run row keep it safe even without.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "payops.schedules.runner-enabled", havingValue = "true", matchIfMissing = true)
class ScheduledPaymentJob {

    private final ScheduleRunnerUseCase runner;

    @Scheduled(fixedDelayString = "${payops.schedules.poll-interval:PT30S}", initialDelayString = "PT20S")
    @SchedulerLock(name = "scheduled-payments", lockAtMostFor = "PT10M")
    void run() {
        int processed = runner.runDue();
        if (processed > 0) {
            log.info("Processed {} due payment schedule(s)", processed);
        }
    }
}
