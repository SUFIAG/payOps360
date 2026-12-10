package com.payops.analytics.adapter.input.scheduler;

import com.payops.analytics.adapter.config.FxProperties;
import com.payops.analytics.application.port.input.FxRateUseCase;
import com.payops.analytics.domain.FxRates;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Loads the last stored FX rates at start-up and refreshes them from the feed once per ECB
 * publication day (default 16:30 Europe/Berlin, Monday to Friday), on one instance at a time.
 * Every instance reloads the stored rates shortly after, so all of them converge on the same
 * day without each calling the feed. Counts {@code payops.fx.refresh{outcome=ok|failed}}.
 */
@Slf4j
@Component
class FxRateJobs {

    private final FxRateUseCase fxRates;
    private final boolean refreshEnabled;
    private final Counter ok;
    private final Counter failed;

    FxRateJobs(FxRateUseCase fxRates, FxProperties properties, Environment environment, MeterRegistry meters) {
        this.fxRates = fxRates;
        this.refreshEnabled = properties.refreshEnabled() && !environment.acceptsProfiles(Profiles.of("test"));
        this.ok = meters.counter("payops.fx.refresh", "outcome", "ok");
        this.failed = meters.counter("payops.fx.refresh", "outcome", "failed");
    }

    @EventListener(ApplicationReadyEvent.class)
    void loadAtStartup() {
        reload();
    }

    @Scheduled(cron = "${payops.fx.refresh-cron:0 30 16 * * MON-FRI}", zone = "Europe/Berlin")
    @SchedulerLock(name = "fx-rates-refresh", lockAtMostFor = "PT10M")
    void refresh() {
        if (!refreshEnabled) {
            return;
        }
        try {
            fxRates.refresh(null, null);
            ok.increment();
        } catch (RuntimeException e) {
            failed.increment();
            log.warn("Scheduled FX refresh failed; the previous rates stay in force: {}", e.getMessage());
        }
    }

    /** Picks up rates stored by whichever instance ran the refresh. */
    @Scheduled(cron = "${payops.fx.reload-cron:0 45 16 * * MON-FRI}", zone = "Europe/Berlin")
    void reload() {
        try {
            FxRates.Snapshot snapshot = fxRates.loadStored();
            log.debug("FX rates in force: {} as of {}", snapshot.source(), snapshot.asOf());
        } catch (RuntimeException e) {
            log.warn("Stored FX rates could not be loaded; keeping the rates in force: {}", e.getMessage());
        }
    }
}
