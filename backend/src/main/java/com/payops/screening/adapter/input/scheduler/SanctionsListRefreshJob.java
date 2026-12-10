package com.payops.screening.adapter.input.scheduler;

import com.payops.screening.application.port.input.SanctionsListUseCase;
import com.payops.screening.application.port.input.SanctionsListUseCase.RefreshOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/** Daily download of the OFAC and UN lists, once across the cluster. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "payops.screening", name = "refresh-enabled", havingValue = "true", matchIfMissing = true)
class SanctionsListRefreshJob {

    private final SanctionsListUseCase lists;

    @Scheduled(cron = "${payops.screening.refresh-cron:0 0 3 * * *}", zone = "UTC")
    @SchedulerLock(name = "sanctions-list-refresh", lockAtMostFor = "PT30M")
    void refresh() {
        List<RefreshOutcome> outcomes = lists.refreshScheduled();
        log.info("Sanctions list refresh finished: {}", outcomes);
    }
}
