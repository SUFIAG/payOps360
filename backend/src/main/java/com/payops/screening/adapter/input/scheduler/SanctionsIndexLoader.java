package com.payops.screening.adapter.input.scheduler;

import com.payops.screening.application.port.input.SanctionsListUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Builds the in-memory index from the database at start-up, then on every instance checks
 * regularly whether another instance applied a newer list. Not cluster-locked on purpose:
 * every instance needs its own index.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class SanctionsIndexLoader {

    private final SanctionsListUseCase lists;

    @EventListener(ApplicationReadyEvent.class)
    void loadOnStartup() {
        try {
            if (lists.reloadIndex() == 0) {
                log.warn("No sanctions list is loaded yet; names are NOT_SCREENED until the first refresh "
                        + "(POST /api/v1/screening/lists/refresh or the daily job)");
            }
        } catch (RuntimeException e) {
            log.error("Could not load the sanctions index at start-up", e);
        }
    }

    @Scheduled(initialDelayString = "${payops.screening.index-sync:PT5M}", fixedDelayString = "${payops.screening.index-sync:PT5M}")
    void sync() {
        try {
            lists.syncIndex();
        } catch (RuntimeException e) {
            log.error("Sanctions index sync failed", e);
        }
    }
}
