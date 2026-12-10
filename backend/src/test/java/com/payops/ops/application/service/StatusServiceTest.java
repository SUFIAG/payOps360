package com.payops.ops.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.ops.application.port.input.StatusAdminUseCase.CreateCommand;
import com.payops.ops.application.port.input.StatusAdminUseCase.OverrideCommand;
import com.payops.ops.application.port.input.StatusAdminUseCase.UpdateCommand;
import com.payops.ops.application.port.output.ComponentOverrideRepository;
import com.payops.ops.application.port.output.ComponentProbe;
import com.payops.ops.application.port.output.StatusIncidentRepository;
import com.payops.ops.domain.ComponentOverride;
import com.payops.ops.domain.ComponentStatus;
import com.payops.ops.domain.NotPlatformOperatorException;
import com.payops.ops.domain.PlatformStatus;
import com.payops.ops.domain.ProbeResult;
import com.payops.ops.domain.StatusComponent;
import com.payops.ops.domain.StatusIncident;
import com.payops.ops.domain.StatusIncidentKind;
import com.payops.ops.domain.StatusIncidentState;
import com.payops.ops.domain.StatusUpdate;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatusServiceTest {

    private static final long OPERATOR_ORG = 1L;
    private static final Actor OPERATOR = new Actor(10L, OPERATOR_ORG, "ops@payops.test", "OPERATIONS_MANAGER");
    private static final Actor TENANT = new Actor(20L, 2L, "ops@tenant.test", "ADMIN");
    private static final RequestContext CTX = new RequestContext("10.0.0.1", "test");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-09T08:00:00Z"));
    private final InMemoryIncidents incidents = new InMemoryIncidents();
    private final InMemoryOverrides overrides = new InMemoryOverrides();
    private final CountingProbe probe = new CountingProbe();
    private final List<AuditEntry> audit = new ArrayList<>();
    private StatusService service;

    @BeforeEach
    void setUp() {
        AuditTrail trail = audit::add;
        service = new StatusService(incidents, overrides, probe, () -> OptionalLong.of(OPERATOR_ORG), trail, clock);
    }

    private CreateCommand incident() {
        return new CreateCommand(StatusIncidentKind.INCIDENT, null, "Webhook delays", "تأخر الإشعارات",
                ComponentStatus.DEGRADED, Set.of(StatusComponent.PROVIDER_WEBHOOKS), null, null,
                "Investigating delayed Stripe webhooks.", "نحقق في التأخير");
    }

    @Test
    void onlyTheOperatorOrganisationCanManageTheStatusPage() {
        assertThat(service.isPlatformOperator(OPERATOR)).isTrue();
        assertThat(service.isPlatformOperator(TENANT)).isFalse();
        assertThatThrownBy(() -> service.create(TENANT, incident(), CTX)).isInstanceOf(NotPlatformOperatorException.class);
        assertThatThrownBy(() -> service.list(TENANT, true)).isInstanceOf(NotPlatformOperatorException.class);
        assertThatThrownBy(() -> service.setOverride(TENANT, StatusComponent.API,
                new OverrideCommand(ComponentStatus.DEGRADED, "x", null, null), CTX))
                .isInstanceOf(NotPlatformOperatorException.class);
        assertThat(incidents.store).isEmpty();
        assertThat(audit).isEmpty();
    }

    @Test
    void withoutAConfiguredOperatorNobodyCanManage() {
        StatusService unconfigured = new StatusService(incidents, overrides, probe, OptionalLong::empty, audit::add, clock);
        assertThat(unconfigured.isPlatformOperator(OPERATOR)).isFalse();
        assertThatThrownBy(() -> unconfigured.create(OPERATOR, incident(), CTX))
                .isInstanceOf(NotPlatformOperatorException.class);
    }

    @Test
    void publishingIsAuditedAndVisibleImmediatelyDespiteTheCache() {
        PlatformStatus before = service.current();
        assertThat(before.overall()).isEqualTo(ComponentStatus.OPERATIONAL);

        StatusIncident created = service.create(OPERATOR, incident(), CTX);
        PlatformStatus after = service.current();
        assertThat(after.overall()).isEqualTo(ComponentStatus.DEGRADED);
        assertThat(after.activeIncidents()).extracting(StatusIncident::publicId).containsExactly(created.publicId());

        service.postUpdate(OPERATOR, created.publicId(),
                new UpdateCommand(StatusIncidentState.IDENTIFIED, "Provider outage confirmed.", null), CTX);
        service.resolve(OPERATOR, created.publicId(), "Recovered.", "تمت الاستعادة", CTX);
        PlatformStatus resolved = service.current();
        assertThat(resolved.overall()).isEqualTo(ComponentStatus.OPERATIONAL);
        assertThat(resolved.recent()).singleElement().satisfies(i -> assertThat(i.updates()).hasSize(3));

        assertThat(audit).hasSize(3).allSatisfy(e -> {
            assertThat(e.action()).isEqualTo(AuditAction.STATUS_INCIDENT_PUBLISHED);
            assertThat(e.organizationId()).isEqualTo(OPERATOR_ORG);
            assertThat(e.resourceId()).isEqualTo(created.publicId().toString());
        });
        assertThat(audit).extracting(e -> e.details().get("operation")).containsExactly("create", "update", "resolve");
    }

    @Test
    void thePublicStatusIsCachedForThirtySeconds() {
        service.current();
        service.current();
        assertThat(probe.calls.get()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(29));
        service.current();
        assertThat(probe.calls.get()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(2));
        service.current();
        assertThat(probe.calls.get()).isEqualTo(2);
    }

    @Test
    void overridesReplaceTheProbeUntilCleared() {
        probe.result = new ProbeResult(StatusComponent.REDIS, ComponentStatus.DEGRADED, "fallbacks");
        assertThat(service.current().overall()).isEqualTo(ComponentStatus.DEGRADED);

        service.setOverride(OPERATOR, StatusComponent.REDIS,
                new OverrideCommand(ComponentStatus.OPERATIONAL, "Known noisy probe during failover test", null, null), CTX);
        assertThat(service.current().overall()).isEqualTo(ComponentStatus.OPERATIONAL);

        service.clearOverride(OPERATOR, StatusComponent.REDIS, CTX);
        assertThat(service.current().overall()).isEqualTo(ComponentStatus.DEGRADED);
        assertThat(audit).extracting(e -> e.details().get("operation")).containsExactly("override", "clear-override");
    }

    @Test
    void theStatusPageStillAnswersWhenIncidentsCannotBeRead() {
        incidents.broken = true;
        probe.result = new ProbeResult(StatusComponent.DATABASE, ComponentStatus.MAJOR_OUTAGE, "unreachable");
        PlatformStatus status = service.current();
        assertThat(status.overall()).isEqualTo(ComponentStatus.MAJOR_OUTAGE);
        assertThat(status.activeIncidents()).isEmpty();
    }

    // ------------------------------------------------------------------ fakes

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static final class CountingProbe implements ComponentProbe {
        final AtomicInteger calls = new AtomicInteger();
        ProbeResult result;

        @Override
        public List<ProbeResult> probeAll() {
            calls.incrementAndGet();
            return result == null ? List.of() : List.of(result);
        }
    }

    static final class InMemoryOverrides implements ComponentOverrideRepository {
        final Map<StatusComponent, ComponentOverride> store = new EnumMap<>(StatusComponent.class);

        @Override
        public List<ComponentOverride> findAll() {
            return List.copyOf(store.values());
        }

        @Override
        public void upsert(ComponentOverride override) {
            store.put(override.component(), override);
        }

        @Override
        public boolean delete(StatusComponent component) {
            return store.remove(component) != null;
        }
    }

    static final class InMemoryIncidents implements StatusIncidentRepository {
        final Map<UUID, StatusIncident> store = new LinkedHashMap<>();
        final AtomicLong ids = new AtomicLong();
        boolean broken;

        @Override
        public StatusIncident save(StatusIncident i) {
            long id = i.id() == null ? ids.incrementAndGet() : i.id();
            List<StatusUpdate> updates = i.updates().stream().map(u -> u.id() != null ? u
                    : new StatusUpdate(ids.incrementAndGet(), u.state(), u.bodyEn(), u.bodyAr(), u.createdBy(),
                    u.createdAt())).toList();
            StatusIncident saved = new StatusIncident(id, i.publicId(), i.kind(), i.state(), i.impact(), i.titleEn(),
                    i.titleAr(), i.components(), i.scheduledStart(), i.scheduledEnd(), i.startedAt(), i.resolvedAt(),
                    i.createdBy(), i.createdAt(), i.updatedAt(), i.version() + 1, updates);
            store.put(saved.publicId(), saved);
            return saved;
        }

        @Override
        public Optional<StatusIncident> findByPublicId(UUID publicId) {
            return Optional.ofNullable(store.get(publicId));
        }

        @Override
        public List<StatusIncident> findOpenOrResolvedSince(Instant resolvedSince) {
            if (broken) {
                throw new IllegalStateException("database down");
            }
            return store.values().stream()
                    .filter(i -> i.resolvedAt() == null || !i.resolvedAt().isBefore(resolvedSince)).toList();
        }

        @Override
        public List<StatusIncident> findAll(int limit) {
            return store.values().stream().limit(limit).toList();
        }
    }
}
