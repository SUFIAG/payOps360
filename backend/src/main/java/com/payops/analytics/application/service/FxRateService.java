package com.payops.analytics.application.service;

import com.payops.analytics.application.port.input.FxRateUseCase;
import com.payops.analytics.application.port.output.FxRateSource;
import com.payops.analytics.application.port.output.FxRateStore;
import com.payops.analytics.domain.FxFeed;
import com.payops.analytics.domain.FxRates;
import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;

/**
 * Keeps {@link FxRates} in step with the daily reference rates. The feed is fetched outside
 * any database transaction; storing and auditing happen after it succeeds.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FxRateService implements FxRateUseCase {

    /** ECB reference rates are set at about 16:00 Central European Time. */
    private static final ZoneId REFERENCE_ZONE = ZoneId.of("Europe/Berlin");
    private static final LocalTime REFERENCE_TIME = LocalTime.of(16, 0);

    private final FxRateSource source;
    private final FxRateStore store;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    public FxRates.Snapshot current() {
        return FxRates.snapshot();
    }

    @Override
    public FxRates.Snapshot loadStored() {
        return store.latest().map(FxRateService::apply).orElseGet(FxRates::snapshot);
    }

    @Override
    public FxRates.Snapshot refresh(Actor actor, RequestContext context) {
        RequestContext ctx = context == null ? RequestContext.internal() : context;
        FxFeed feed;
        try {
            feed = source.fetchLatest();
        } catch (RuntimeException e) {
            log.warn("FX refresh failed: {}", e.toString());
            audit(actor, ctx, AuditOutcome.FAILURE, "unavailable",
                    Map.of("error", e.getClass().getSimpleName()));
            throw new DomainException("FX_REFRESH_FAILED", "The FX rate feed could not be read. Rates were not changed.");
        }
        store.save(feed, clock.instant());
        FxRates.Snapshot applied = apply(feed);
        audit(actor, ctx, AuditOutcome.SUCCESS, feed.asOf().toString(),
                Map.of("source", feed.source(), "currencies", String.valueOf(feed.perUsd().size())));
        log.info("FX rates refreshed from {} for {} ({} currencies)", feed.source(), feed.asOf(), feed.perUsd().size());
        return applied;
    }

    static Instant referenceInstant(LocalDate date) {
        return date.atTime(REFERENCE_TIME).atZone(REFERENCE_ZONE).toInstant();
    }

    private static FxRates.Snapshot apply(FxFeed feed) {
        return FxRates.apply(feed.perUsd(), referenceInstant(feed.asOf()), feed.source());
    }

    private void audit(Actor actor, RequestContext ctx, AuditOutcome outcome, String resourceId,
                       Map<String, String> details) {
        // The scheduled run has no tenant: it is recorded on the global audit chain as the system.
        auditTrail.record(new AuditEntry(actor == null ? null : actor.organizationId(),
                actor == null ? 0L : actor.userId(), actor == null ? "system@payops360" : actor.email(),
                AuditAction.FX_RATES_REFRESHED, "FX_RATES", resourceId, outcome, ctx.ipAddress(), ctx.userAgent(), details, clock.instant()));
    }
}
