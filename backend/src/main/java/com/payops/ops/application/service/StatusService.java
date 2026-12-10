package com.payops.ops.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.ops.application.port.input.PublicStatusUseCase;
import com.payops.ops.application.port.input.StatusAdminUseCase;
import com.payops.ops.application.port.output.ComponentOverrideRepository;
import com.payops.ops.application.port.output.ComponentProbe;
import com.payops.ops.application.port.output.OperatorOrganization;
import com.payops.ops.application.port.output.StatusIncidentRepository;
import com.payops.ops.domain.ComponentOverride;
import com.payops.ops.domain.NotPlatformOperatorException;
import com.payops.ops.domain.PlatformStatus;
import com.payops.ops.domain.StatusComponent;
import com.payops.ops.domain.StatusIncident;
import com.payops.ops.domain.StatusIncidentKind;
import com.payops.ops.domain.StatusUpdate;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.NotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Public platform status and its management.
 * <p>
 * The public status is cached for {@link #CACHE_TTL} per instance, so a burst of visitors runs
 * the probes and the incident query at most once per period. Every management change drops the
 * cache, so a published update is visible on the next request. The public read is deliberately
 * not transactional: when the database is down the page must still answer (with the database
 * shown as down) instead of failing to obtain a connection.
 */
@Slf4j
@Service
public class StatusService implements PublicStatusUseCase, StatusAdminUseCase {

    static final Duration CACHE_TTL = Duration.ofSeconds(30);
    private static final int ADMIN_LIST_LIMIT = 200;

    private final StatusIncidentRepository incidents;
    private final ComponentOverrideRepository overrides;
    private final ComponentProbe probe;
    private final OperatorOrganization operator;
    private final AuditTrail auditTrail;
    private final Clock clock;

    private record Cached(PlatformStatus status, Instant at) {
    }

    private volatile Cached cached;
    private final Object refreshLock = new Object();

    public StatusService(StatusIncidentRepository incidents, ComponentOverrideRepository overrides,
                         ComponentProbe probe, OperatorOrganization operator, AuditTrail auditTrail, Clock clock) {
        this.incidents = incidents;
        this.overrides = overrides;
        this.probe = probe;
        this.operator = operator;
        this.auditTrail = auditTrail;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ public

    @Override
    public PlatformStatus current() {
        Cached snapshot = cached;
        Instant now = clock.instant();
        if (snapshot != null && snapshot.at().plus(CACHE_TTL).isAfter(now)) {
            return snapshot.status();
        }
        synchronized (refreshLock) {
            snapshot = cached;
            if (snapshot != null && snapshot.at().plus(CACHE_TTL).isAfter(now)) {
                return snapshot.status();
            }
            PlatformStatus fresh = compute(now);
            cached = new Cached(fresh, now);
            return fresh;
        }
    }

    private PlatformStatus compute(Instant now) {
        var probes = probe.probeAll();
        List<ComponentOverride> activeOverrides;
        List<StatusIncident> items;
        try {
            activeOverrides = overrides.findAll();
            items = incidents.findOpenOrResolvedSince(now.minus(PlatformStatus.HISTORY));
        } catch (RuntimeException e) {
            // Database unreachable: the probes already report it; show what is known.
            log.warn("Status page could not read incidents: {}", e.toString());
            activeOverrides = List.of();
            items = List.of();
        }
        return PlatformStatus.compute(probes, activeOverrides, items, now);
    }

    void invalidate() {
        cached = null;
    }

    // ------------------------------------------------------------------ management

    @Override
    public boolean isPlatformOperator(Actor actor) {
        OptionalLong id = operator.id();
        return id.isPresent() && id.getAsLong() == actor.organizationId();
    }

    private void requireOperator(Actor actor) {
        if (!isPlatformOperator(actor)) {
            throw new NotPlatformOperatorException();
        }
    }

    @Override
    public PlatformStatus liveStatus(Actor actor) {
        requireOperator(actor);
        PlatformStatus fresh = compute(clock.instant());
        cached = new Cached(fresh, fresh.generatedAt());
        return fresh;
    }

    @Override
    @Transactional(readOnly = true)
    public List<StatusIncident> list(Actor actor, boolean includeClosed) {
        requireOperator(actor);
        List<StatusIncident> all = incidents.findAll(ADMIN_LIST_LIMIT);
        return includeClosed ? all : all.stream().filter(StatusIncident::open).toList();
    }

    @Override
    @Transactional
    public StatusIncident create(Actor actor, CreateCommand c, RequestContext context) {
        requireOperator(actor);
        StatusIncident opened = StatusIncident.open(c.kind(), c.state(), c.titleEn(), c.titleAr(), c.impact(),
                c.components(), c.scheduledStart(), c.scheduledEnd(), c.messageEn(), c.messageAr(), actor.userId(),
                clock.instant());
        StatusIncident saved = incidents.save(opened);
        audit(actor, saved, "create", context);
        invalidate();
        return saved;
    }

    @Override
    @Transactional
    public StatusIncident edit(Actor actor, UUID id, EditCommand c, RequestContext context) {
        requireOperator(actor);
        StatusIncident edited = load(id).edit(c.titleEn(), c.titleAr(), c.impact(), c.components(),
                c.scheduledStart(), c.scheduledEnd(), clock.instant());
        StatusIncident saved = incidents.save(edited);
        audit(actor, saved, "edit", context);
        invalidate();
        return saved;
    }

    @Override
    @Transactional
    public StatusIncident postUpdate(Actor actor, UUID id, UpdateCommand c, RequestContext context) {
        requireOperator(actor);
        StatusIncident updated = load(id).postUpdate(c.state(), c.messageEn(), c.messageAr(), actor.userId(),
                clock.instant());
        StatusIncident saved = incidents.save(updated);
        audit(actor, saved, "update", context);
        invalidate();
        return saved;
    }

    @Override
    @Transactional
    public StatusIncident resolve(Actor actor, UUID id, String bodyEn, String bodyAr, RequestContext context) {
        requireOperator(actor);
        StatusIncident resolved = load(id).resolve(bodyEn, bodyAr, actor.userId(), clock.instant());
        StatusIncident saved = incidents.save(resolved);
        audit(actor, saved, "resolve", context);
        invalidate();
        return saved;
    }

    @Override
    @Transactional
    public ComponentOverride setOverride(Actor actor, StatusComponent component, OverrideCommand c,
                                         RequestContext context) {
        requireOperator(actor);
        ComponentOverride override = ComponentOverride.set(component, c.status(), c.reasonEn(), c.reasonAr(),
                c.expiresAt(), actor.userId(), clock.instant());
        overrides.upsert(override);
        Map<String, String> details = new LinkedHashMap<>();
        details.put("operation", "override");
        details.put("component", component.name());
        details.put("status", override.status().name());
        details.put("expiresAt", String.valueOf(override.expiresAt()));
        record(actor, "STATUS_COMPONENT", component.name(), details, context);
        invalidate();
        return override;
    }

    @Override
    @Transactional
    public void clearOverride(Actor actor, StatusComponent component, RequestContext context) {
        requireOperator(actor);
        if (!overrides.delete(component)) {
            throw new NotFoundException("Override", component.name());
        }
        record(actor, "STATUS_COMPONENT", component.name(),
                Map.of("operation", "clear-override", "component", component.name()), context);
        invalidate();
    }

    private StatusIncident load(UUID id) {
        return incidents.findByPublicId(id).orElseThrow(() -> new NotFoundException("Status incident", String.valueOf(id)));
    }

    private void audit(Actor actor, StatusIncident incident, String operation, RequestContext context) {
        StatusUpdate last = incident.updates().isEmpty() ? null : incident.updates().get(incident.updates().size() - 1);
        Map<String, String> details = new LinkedHashMap<>();
        details.put("operation", operation);
        details.put("kind", incident.kind().name());
        details.put("state", incident.state().name());
        details.put("impact", incident.impact().name());
        details.put("components", incident.components().stream().map(Enum::name).collect(Collectors.joining(",")));
        details.put("title", incident.titleEn());
        if (last != null && !"edit".equals(operation)) {
            details.put("message", abbreviate(last.bodyEn()));
        }
        record(actor, incident.kind() == StatusIncidentKind.INCIDENT ? "STATUS_INCIDENT" : "STATUS_MAINTENANCE",
                incident.publicId().toString(), details, context);
    }

    private void record(Actor actor, String resourceType, String resourceId, Map<String, String> details,
                        RequestContext context) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.STATUS_INCIDENT_PUBLISHED, resourceType, resourceId, AuditOutcome.SUCCESS,
                context.ipAddress(), context.userAgent(), details, clock.instant()));
    }

    private static String abbreviate(String text) {
        return text.length() <= 300 ? text : text.substring(0, 297) + "...";
    }
}
