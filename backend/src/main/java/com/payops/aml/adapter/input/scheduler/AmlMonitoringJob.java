package com.payops.aml.adapter.input.scheduler;

import com.payops.aml.application.port.input.AmlMonitoringUseCase;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * Runs AML monitoring every {@code payops.aml.scan-interval} (default one minute) on one
 * instance. Payments become eligible {@code payops.aml.scan-lag} (default 30 seconds) after
 * their last change, so a transaction that commits late is not skipped by the watermark.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "payops.aml", name = "monitoring-enabled", havingValue = "true", matchIfMissing = true)
class AmlMonitoringJob {

    private final AmlMonitoringUseCase monitoring;
    private final Clock clock;

    @Value("${payops.aml.scan-lag:PT30S}")
    private Duration lag;

    @Scheduled(fixedDelayString = "${payops.aml.scan-interval:PT1M}", initialDelayString = "PT45S")
    @SchedulerLock(name = "aml-monitoring", lockAtMostFor = "PT10M")
    void scan() {
        monitoring.scan(clock.instant().minus(lag));
    }
}
