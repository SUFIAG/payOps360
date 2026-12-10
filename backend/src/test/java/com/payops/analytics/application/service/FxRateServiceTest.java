package com.payops.analytics.application.service;

import com.payops.analytics.application.port.output.FxRateStore;
import com.payops.analytics.domain.FxFeed;
import com.payops.analytics.domain.FxRates;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FxRateServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-07T15:30:00Z");
    private static final FxFeed FEED = new FxFeed(LocalDate.of(2026, 12, 7),
            Map.of("EUR", new BigDecimal("0.950000"), "USD", new BigDecimal("1.000000")), "ECB");

    private final List<AuditEntry> audits = new ArrayList<>();
    private final InMemoryStore store = new InMemoryStore();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @AfterEach
    void restore() {
        FxRates.reset();
    }

    @Test
    void scheduledRefreshStoresAppliesAndAuditsAsTheSystem() {
        FxRateService service = new FxRateService(() -> FEED, store, audits::add, clock);

        FxRates.Snapshot snapshot = service.refresh(null, null);

        assertThat(snapshot.source()).isEqualTo("ECB");
        assertThat(snapshot.asOf()).isEqualTo(Instant.parse("2026-12-07T15:00:00Z")); // 16:00 CET
        assertThat(FxRates.perUsd()).containsEntry("EUR", new BigDecimal("0.950000"));
        assertThat(store.saved).isEqualTo(FEED);
        assertThat(audits).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo(AuditAction.FX_RATES_REFRESHED);
            assertThat(a.organizationId()).isNull();
            assertThat(a.actorEmail()).isEqualTo("system@payops360");
            assertThat(a.outcome()).isEqualTo(AuditOutcome.SUCCESS);
            assertThat(a.resourceId()).isEqualTo("2026-12-07");
        });
    }

    @Test
    void manualRefreshIsAuditedOnTheCallersTenant() {
        FxRateService service = new FxRateService(() -> FEED, store, audits::add, clock);
        Actor actor = new Actor(7, 42, "ops@example.com", "ADMIN");

        service.refresh(actor, new RequestContext("10.0.0.1", "test"));

        assertThat(audits).singleElement().satisfies(a -> {
            assertThat(a.organizationId()).isEqualTo(42L);
            assertThat(a.actorUserId()).isEqualTo(7L);
            assertThat(a.ipAddress()).isEqualTo("10.0.0.1");
        });
    }

    @Test
    void feedFailureKeepsTheRatesAndIsAuditedAsFailure() {
        FxRateService service = new FxRateService(() -> {
            throw new IllegalStateException("down");
        }, store, audits::add, clock);

        assertThatThrownBy(() -> service.refresh(null, null))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).code()).isEqualTo("FX_REFRESH_FAILED");
        assertThat(FxRates.snapshot().source()).isEqualTo(FxRates.BUILT_IN);
        assertThat(store.saved).isNull();
        assertThat(audits).singleElement().extracting(AuditEntry::outcome).isEqualTo(AuditOutcome.FAILURE);
    }

    @Test
    void loadStoredAppliesTheLatestStoredDay() {
        store.saved = FEED;
        FxRateService service = new FxRateService(() -> {
            throw new AssertionError("must not fetch");
        }, store, audits::add, clock);

        assertThat(service.loadStored().source()).isEqualTo("ECB");
        assertThat(FxRates.perUsd()).containsEntry("EUR", new BigDecimal("0.950000"));
        assertThat(audits).isEmpty();
    }

    @Test
    void loadStoredWithoutRowsKeepsTheBuiltInTable() {
        FxRateService service = new FxRateService(() -> FEED, store, audits::add, clock);
        assertThat(service.loadStored().source()).isEqualTo(FxRates.BUILT_IN);
    }

    private static final class InMemoryStore implements FxRateStore {
        FxFeed saved;

        @Override
        public void save(FxFeed feed, Instant fetchedAt) {
            saved = feed;
        }

        @Override
        public Optional<FxFeed> latest() {
            return Optional.ofNullable(saved);
        }
    }
}
