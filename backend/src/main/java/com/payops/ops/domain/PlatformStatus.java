package com.payops.ops.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The platform status at one moment. A component's status is, in order:
 * <ol>
 *     <li>the probe result, or the operator's override when one is in force;</li>
 *     <li>made worse (never better) by the impact of every open incident and every running
 *         maintenance window that lists the component.</li>
 * </ol>
 * The overall status is the worst component status.
 */
public record PlatformStatus(ComponentStatus overall, List<ComponentState> components,
                             List<StatusIncident> activeIncidents, List<StatusIncident> maintenance,
                             List<StatusIncident> recent, Instant generatedAt) {

    /** How far back resolved items stay on the page. */
    public static final Duration HISTORY = Duration.ofDays(14);

    public record ComponentState(StatusComponent component, ComponentStatus status, ComponentStatus probeStatus,
                                 String probeDetail, ComponentOverride override, boolean maintenance) {
    }

    public static PlatformStatus compute(List<ProbeResult> probes, List<ComponentOverride> overrides,
                                         List<StatusIncident> incidents, Instant now) {
        Map<StatusComponent, ProbeResult> byComponent = new EnumMap<>(StatusComponent.class);
        probes.forEach(p -> byComponent.put(p.component(), p));
        Map<StatusComponent, ComponentOverride> overrideBy = new EnumMap<>(StatusComponent.class);
        overrides.stream().filter(o -> o.effective(now)).forEach(o -> overrideBy.put(o.component(), o));

        List<ComponentState> states = new ArrayList<>();
        for (StatusComponent component : StatusComponent.values()) {
            ProbeResult probe = byComponent.get(component);
            ComponentStatus probeStatus = probe == null ? ComponentStatus.OPERATIONAL : probe.status();
            ComponentOverride override = overrideBy.get(component);
            ComponentStatus status = override == null ? probeStatus : override.status();
            boolean inMaintenance = false;
            for (StatusIncident incident : incidents) {
                if (incident.components().contains(component) && incident.affectsStatus(now)) {
                    status = status.worst(incident.impact());
                    inMaintenance |= incident.kind() == StatusIncidentKind.MAINTENANCE;
                }
            }
            states.add(new ComponentState(component, status, probeStatus, probe == null ? null : probe.detail(),
                    override, inMaintenance));
        }
        ComponentStatus overall = ComponentStatus.worstOf(states.stream().map(ComponentState::status).toList());

        Instant since = now.minus(HISTORY);
        Comparator<StatusIncident> newestFirst = Comparator.comparing(StatusIncident::startedAt).reversed();
        List<StatusIncident> active = incidents.stream()
                .filter(i -> i.kind() == StatusIncidentKind.INCIDENT && i.open()).sorted(newestFirst).toList();
        List<StatusIncident> maintenance = incidents.stream()
                .filter(i -> i.kind() == StatusIncidentKind.MAINTENANCE && i.open())
                .sorted(Comparator.comparing(StatusIncident::startedAt)).toList();
        List<StatusIncident> recent = incidents.stream()
                .filter(i -> !i.open() && i.resolvedAt() != null && !i.resolvedAt().isBefore(since))
                .sorted(Comparator.comparing(StatusIncident::resolvedAt).reversed()).toList();
        return new PlatformStatus(overall, List.copyOf(states), active, maintenance, recent, now);
    }
}
