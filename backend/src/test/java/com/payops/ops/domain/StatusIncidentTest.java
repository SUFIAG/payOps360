package com.payops.ops.domain;

import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatusIncidentTest {

    private static final Instant NOW = Instant.parse("2026-12-09T08:00:00Z");

    private static StatusIncident incident(ComponentStatus impact, Set<StatusComponent> components) {
        return StatusIncident.open(StatusIncidentKind.INCIDENT, null, "Delayed webhooks", "تأخر الإشعارات", impact,
                components, null, null, "We are investigating.", null, 1L, NOW);
    }

    private static StatusIncident maintenance(Instant start, Instant end) {
        return StatusIncident.open(StatusIncidentKind.MAINTENANCE, null, "Database upgrade", null,
                ComponentStatus.DEGRADED, Set.of(StatusComponent.DATABASE), start, end, "PostgreSQL minor upgrade.",
                "ترقية قاعدة البيانات", 1L, NOW);
    }

    @Test
    void anIncidentOpensInvestigatingWithItsFirstUpdate() {
        StatusIncident i = incident(ComponentStatus.PARTIAL_OUTAGE, Set.of(StatusComponent.PROVIDER_WEBHOOKS));
        assertThat(i.state()).isEqualTo(StatusIncidentState.INVESTIGATING);
        assertThat(i.open()).isTrue();
        assertThat(i.startedAt()).isEqualTo(NOW);
        assertThat(i.updates()).singleElement().satisfies(u -> {
            assertThat(u.state()).isEqualTo(StatusIncidentState.INVESTIGATING);
            assertThat(u.bodyEn()).isEqualTo("We are investigating.");
            assertThat(u.bodyAr()).isNull();
        });
    }

    @Test
    void anIncidentNeedsAnImpactAComponentAndEnglishText() {
        assertThatThrownBy(() -> incident(ComponentStatus.OPERATIONAL, Set.of(StatusComponent.API)))
                .isInstanceOf(DomainException.class).extracting(e -> ((DomainException) e).code())
                .isEqualTo("STATUS_IMPACT_REQUIRED");
        assertThatThrownBy(() -> incident(ComponentStatus.DEGRADED, Set.of()))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_COMPONENTS_REQUIRED");
        assertThatThrownBy(() -> StatusIncident.open(StatusIncidentKind.INCIDENT, null, "  ", "عنوان",
                ComponentStatus.DEGRADED, Set.of(StatusComponent.API), null, null, "x", null, 1L, NOW))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_TITLE_REQUIRED");
        assertThatThrownBy(() -> StatusIncident.open(StatusIncidentKind.INCIDENT, StatusIncidentState.RESOLVED, "t",
                null, ComponentStatus.DEGRADED, Set.of(StatusComponent.API), null, null, "x", null, 1L, NOW))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_INVALID_STATE");
    }

    @Test
    void updatesMoveThroughTheLifecycleAndResolvingClosesTheIncident() {
        StatusIncident i = incident(ComponentStatus.MAJOR_OUTAGE, Set.of(StatusComponent.API));
        i = i.postUpdate(StatusIncidentState.IDENTIFIED, "Root cause found.", "تم تحديد السبب", 2L, NOW.plusSeconds(60));
        i = i.postUpdate(StatusIncidentState.MONITORING, "Fix deployed.", null, 2L, NOW.plusSeconds(120));
        // Back to investigating is allowed while open.
        i = i.postUpdate(StatusIncidentState.INVESTIGATING, "Errors returned.", null, 2L, NOW.plusSeconds(180));
        StatusIncident resolved = i.resolve("All clear.", "تم الحل", 2L, NOW.plusSeconds(240));

        assertThat(resolved.state()).isEqualTo(StatusIncidentState.RESOLVED);
        assertThat(resolved.resolvedAt()).isEqualTo(NOW.plusSeconds(240));
        assertThat(resolved.updates()).hasSize(5);
        assertThat(resolved.open()).isFalse();

        assertThatThrownBy(() -> resolved.postUpdate(StatusIncidentState.MONITORING, "again", null, 2L, NOW))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_INCIDENT_CLOSED");
        assertThatThrownBy(() -> resolved.edit("New", null, null, null, null, null, NOW))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_INCIDENT_CLOSED");
    }

    @Test
    void anIncidentCannotUseMaintenanceStates() {
        StatusIncident i = incident(ComponentStatus.DEGRADED, Set.of(StatusComponent.API));
        assertThatThrownBy(() -> i.postUpdate(StatusIncidentState.IN_PROGRESS, "x", null, 1L, NOW))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_INVALID_TRANSITION");
    }

    @Test
    void maintenanceNeedsAValidFutureWindowOfAtMostSevenDays() {
        Instant start = NOW.plus(Duration.ofHours(2));
        assertThat(maintenance(start, start.plus(Duration.ofHours(1))).state()).isEqualTo(StatusIncidentState.SCHEDULED);
        assertThatThrownBy(() -> maintenance(start, start))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_INVALID_WINDOW");
        assertThatThrownBy(() -> maintenance(start, start.plus(Duration.ofDays(8))))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_INVALID_WINDOW");
        assertThatThrownBy(() -> maintenance(NOW.minus(Duration.ofHours(3)), NOW.minus(Duration.ofHours(1))))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_INVALID_WINDOW");
    }

    @Test
    void maintenanceAffectsStatusOnlyInsideItsWindowOrOnceStarted() {
        Instant start = NOW.plus(Duration.ofHours(2));
        StatusIncident m = maintenance(start, start.plus(Duration.ofHours(1)));
        assertThat(m.affectsStatus(NOW)).isFalse();
        assertThat(m.affectsStatus(start.plusSeconds(1))).isTrue();
        StatusIncident started = m.postUpdate(StatusIncidentState.IN_PROGRESS, "Started early.", null, 1L, NOW);
        assertThat(started.affectsStatus(NOW)).isTrue();
        assertThat(started.startedAt()).isEqualTo(NOW);
        StatusIncident done = started.resolve("Done.", null, 1L, NOW.plusSeconds(600));
        assertThat(done.state()).isEqualTo(StatusIncidentState.COMPLETED);
        assertThat(done.affectsStatus(NOW.plusSeconds(601))).isFalse();
    }

    @Test
    void resolvingAMaintenanceThatNeverStartedCancelsIt() {
        Instant start = NOW.plus(Duration.ofHours(2));
        StatusIncident m = maintenance(start, start.plus(Duration.ofHours(1)));
        assertThat(m.resolve("Postponed.", null, 1L, NOW).state()).isEqualTo(StatusIncidentState.CANCELLED);
        assertThatThrownBy(() -> m.postUpdate(StatusIncidentState.COMPLETED, "skip", null, 1L, NOW))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_INVALID_TRANSITION");
    }

    @Test
    void platformStatusTakesTheWorstOfProbeOverrideAndOpenIncidents() {
        StatusIncident outage = incident(ComponentStatus.PARTIAL_OUTAGE, Set.of(StatusComponent.PROVIDER_WEBHOOKS));
        StatusIncident resolved = incident(ComponentStatus.MAJOR_OUTAGE, Set.of(StatusComponent.API))
                .resolve("fixed", null, 1L, NOW.minus(Duration.ofDays(1)));
        StatusIncident old = incident(ComponentStatus.MAJOR_OUTAGE, Set.of(StatusComponent.API))
                .resolve("fixed", null, 1L, NOW.minus(Duration.ofDays(20)));
        List<ProbeResult> probes = List.of(
                new ProbeResult(StatusComponent.DATABASE, ComponentStatus.DEGRADED, "slow"),
                new ProbeResult(StatusComponent.REDIS, ComponentStatus.DEGRADED, "flapping"));
        ComponentOverride redisOk = ComponentOverride.set(StatusComponent.REDIS, ComponentStatus.OPERATIONAL,
                "Known flapping probe", null, null, 1L, NOW);
        ComponentOverride expired = new ComponentOverride(StatusComponent.API, ComponentStatus.MAJOR_OUTAGE, "old",
                null, NOW.minusSeconds(1), 1L, NOW.minus(Duration.ofHours(1)));

        PlatformStatus status = PlatformStatus.compute(probes, List.of(redisOk, expired),
                List.of(outage, resolved, old), NOW);

        assertThat(status.overall()).isEqualTo(ComponentStatus.PARTIAL_OUTAGE);
        assertThat(status.components()).extracting(PlatformStatus.ComponentState::component)
                .containsExactly(StatusComponent.values());
        assertThat(state(status, StatusComponent.API).status()).isEqualTo(ComponentStatus.OPERATIONAL);
        assertThat(state(status, StatusComponent.DATABASE).status()).isEqualTo(ComponentStatus.DEGRADED);
        assertThat(state(status, StatusComponent.REDIS).status()).isEqualTo(ComponentStatus.OPERATIONAL);
        assertThat(state(status, StatusComponent.REDIS).probeStatus()).isEqualTo(ComponentStatus.DEGRADED);
        assertThat(state(status, StatusComponent.PROVIDER_WEBHOOKS).status()).isEqualTo(ComponentStatus.PARTIAL_OUTAGE);
        assertThat(status.activeIncidents()).containsExactly(outage);
        assertThat(status.recent()).containsExactly(resolved);
    }

    @Test
    void runningMaintenanceFlagsItsComponents() {
        Instant start = NOW.minus(Duration.ofMinutes(10));
        StatusIncident m = StatusIncident.open(StatusIncidentKind.MAINTENANCE, null, "Failover test", null,
                ComponentStatus.OPERATIONAL, Set.of(StatusComponent.REDIS), start, NOW.plus(Duration.ofHours(1)),
                "Testing ElastiCache failover.", null, 1L, start);
        PlatformStatus status = PlatformStatus.compute(List.of(), List.of(), List.of(m), NOW);
        assertThat(state(status, StatusComponent.REDIS).maintenance()).isTrue();
        assertThat(state(status, StatusComponent.REDIS).status()).isEqualTo(ComponentStatus.OPERATIONAL);
        assertThat(status.maintenance()).containsExactly(m);
    }

    @Test
    void overridesNeedAnEnglishReasonAndAFutureExpiry() {
        assertThatThrownBy(() -> ComponentOverride.set(StatusComponent.API, ComponentStatus.DEGRADED, " ", null, null, 1L, NOW))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_OVERRIDE_REASON_REQUIRED");
        assertThatThrownBy(() -> ComponentOverride.set(StatusComponent.API, ComponentStatus.DEGRADED, "r", null,
                NOW.minusSeconds(5), 1L, NOW))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("STATUS_OVERRIDE_INVALID");
    }

    @Test
    void accessReviewFlagsInactivePrivilegedAndUnenrolledAccounts() {
        AccountSnapshot idleAdmin = new AccountSnapshot(1, "a@x.test", "A", "ADMIN", "ACTIVE", false,
                NOW.minus(Duration.ofDays(120)), NOW.minus(Duration.ofDays(400)), NOW, false);
        AccountSnapshot fresh = new AccountSnapshot(2, "b@x.test", "B", "ANALYST", "ACTIVE", true,
                NOW.minus(Duration.ofDays(1)), NOW.minus(Duration.ofDays(30)), NOW, false);
        AccountSnapshot never = new AccountSnapshot(3, "c@x.test", "C", "SUPPORT", "ACTIVE", true, null,
                NOW.minus(Duration.ofDays(30)), NOW, true);
        AccountSnapshot disabled = new AccountSnapshot(4, "d@x.test", "D", "ADMIN", "DISABLED", false, null,
                NOW.minus(Duration.ofDays(30)), NOW, false);

        assertThat(idleAdmin.findings(true, NOW)).containsExactly(AccountSnapshot.Finding.INACTIVE_90_DAYS,
                AccountSnapshot.Finding.PRIVILEGED_WITHOUT_MFA, AccountSnapshot.Finding.MFA_NOT_ENROLLED);
        assertThat(fresh.findings(true, NOW)).isEmpty();
        assertThat(never.findings(false, NOW)).containsExactly(AccountSnapshot.Finding.NEVER_SIGNED_IN);
        assertThat(disabled.findings(true, NOW)).isEmpty();
    }

    private static PlatformStatus.ComponentState state(PlatformStatus status, StatusComponent component) {
        return status.components().stream().filter(c -> c.component() == component).findFirst().orElseThrow();
    }
}
