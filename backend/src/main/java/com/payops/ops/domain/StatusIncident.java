package com.payops.ops.domain;

import com.payops.shared.domain.DomainException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A public status item: an incident or a maintenance window, with its update timeline.
 * Immutable; every change returns a new instance. English text is mandatory, Arabic optional
 * (the page falls back to English), so an urgent notice is never held up by translation.
 */
public record StatusIncident(
        Long id,
        UUID publicId,
        StatusIncidentKind kind,
        StatusIncidentState state,
        ComponentStatus impact,
        String titleEn,
        String titleAr,
        Set<StatusComponent> components,
        Instant scheduledStart,
        Instant scheduledEnd,
        Instant startedAt,
        Instant resolvedAt,
        Long createdBy,
        Instant createdAt,
        Instant updatedAt,
        long version,
        List<StatusUpdate> updates) {

    public static final int MAX_TITLE = 200;
    public static final int MAX_BODY = 4000;
    public static final Duration MAX_MAINTENANCE = Duration.ofDays(7);

    public StatusIncident {
        components = components == null || components.isEmpty()
                ? EnumSet.noneOf(StatusComponent.class) : EnumSet.copyOf(components);
        updates = updates == null ? List.of() : List.copyOf(updates);
    }

    /** Opens an incident or schedules a maintenance window, with its first timeline entry. */
    public static StatusIncident open(StatusIncidentKind kind, StatusIncidentState initialState, String titleEn,
                                      String titleAr, ComponentStatus impact, Collection<StatusComponent> components,
                                      Instant scheduledStart, Instant scheduledEnd, String bodyEn, String bodyAr,
                                      long actorUserId, Instant now) {
        if (kind == null) {
            throw new DomainException("STATUS_KIND_REQUIRED", "kind must be INCIDENT or MAINTENANCE");
        }
        String en = requireText(titleEn, MAX_TITLE, "STATUS_TITLE_REQUIRED", "An English title is required");
        String ar = optionalText(titleAr, MAX_TITLE);
        Set<StatusComponent> affected = requireComponents(components);
        StatusIncidentState state;
        Instant started;
        Instant start = null;
        Instant end = null;
        ComponentStatus effectiveImpact;
        if (kind == StatusIncidentKind.INCIDENT) {
            state = initialState == null ? StatusIncidentState.INVESTIGATING : initialState;
            if (state.kind() != kind || state.terminal()) {
                throw new DomainException("STATUS_INVALID_STATE",
                        "A new incident starts as INVESTIGATING, IDENTIFIED or MONITORING");
            }
            effectiveImpact = requireIncidentImpact(impact);
            started = now;
        } else {
            state = StatusIncidentState.SCHEDULED;
            if (initialState != null && initialState != StatusIncidentState.SCHEDULED) {
                throw new DomainException("STATUS_INVALID_STATE", "A maintenance window starts as SCHEDULED");
            }
            validateWindow(scheduledStart, scheduledEnd, now);
            start = scheduledStart;
            end = scheduledEnd;
            effectiveImpact = impact == null ? ComponentStatus.DEGRADED : impact;
            started = scheduledStart;
        }
        StatusUpdate first = new StatusUpdate(null, state,
                requireText(bodyEn, MAX_BODY, "STATUS_MESSAGE_REQUIRED", "An English message is required"),
                optionalText(bodyAr, MAX_BODY), actorUserId, now);
        return new StatusIncident(null, UUID.randomUUID(), kind, state, effectiveImpact, en, ar, affected, start, end,
                started, null, actorUserId, now, now, 0, List.of(first));
    }

    /** Changes title, impact, components and (maintenance only) the window of an open item. */
    public StatusIncident edit(String newTitleEn, String newTitleAr, ComponentStatus newImpact,
                               Collection<StatusComponent> newComponents, Instant newStart, Instant newEnd,
                               Instant now) {
        requireOpen();
        String en = newTitleEn == null ? titleEn
                : requireText(newTitleEn, MAX_TITLE, "STATUS_TITLE_REQUIRED", "An English title is required");
        String ar = newTitleAr == null ? titleAr : optionalText(newTitleAr, MAX_TITLE);
        Set<StatusComponent> affected = newComponents == null ? components : requireComponents(newComponents);
        ComponentStatus nextImpact = newImpact == null ? impact
                : kind == StatusIncidentKind.INCIDENT ? requireIncidentImpact(newImpact) : newImpact;
        Instant start = scheduledStart;
        Instant end = scheduledEnd;
        Instant started = startedAt;
        if (kind == StatusIncidentKind.MAINTENANCE && (newStart != null || newEnd != null)) {
            start = newStart == null ? scheduledStart : newStart;
            end = newEnd == null ? scheduledEnd : newEnd;
            if (state == StatusIncidentState.IN_PROGRESS && !start.equals(scheduledStart)) {
                throw new DomainException("STATUS_WINDOW_STARTED", "A maintenance window in progress keeps its start");
            }
            validateWindow(start, end, now);
            if (state == StatusIncidentState.SCHEDULED) {
                started = start;
            }
        }
        return new StatusIncident(id, publicId, kind, state, nextImpact, en, ar, affected, start, end, started,
                resolvedAt, createdBy, createdAt, now, version, updates);
    }

    /** Appends a timeline entry and moves to {@code next}; a terminal state closes the item. */
    public StatusIncident postUpdate(StatusIncidentState next, String bodyEn, String bodyAr, long actorUserId,
                                     Instant now) {
        requireOpen();
        StatusIncidentState target = next == null ? state : next;
        if (!state.canMoveTo(target)) {
            throw new DomainException("STATUS_INVALID_TRANSITION",
                    "A " + kind.name().toLowerCase() + " cannot move from " + state + " to " + target);
        }
        StatusUpdate update = new StatusUpdate(null, target,
                requireText(bodyEn, MAX_BODY, "STATUS_MESSAGE_REQUIRED", "An English message is required"),
                optionalText(bodyAr, MAX_BODY), actorUserId, now);
        List<StatusUpdate> timeline = new ArrayList<>(updates);
        timeline.add(update);
        Instant started = startedAt;
        if (state == StatusIncidentState.SCHEDULED && target == StatusIncidentState.IN_PROGRESS) {
            started = now;
        }
        Instant resolved = target.terminal() ? now : null;
        return new StatusIncident(id, publicId, kind, target, impact, titleEn, titleAr, components, scheduledStart,
                scheduledEnd, started, resolved, createdBy, createdAt, now, version, timeline);
    }

    /** Resolves an incident, or completes a maintenance window (cancels it if it never started). */
    public StatusIncident resolve(String bodyEn, String bodyAr, long actorUserId, Instant now) {
        StatusIncidentState target = kind == StatusIncidentKind.INCIDENT ? StatusIncidentState.RESOLVED
                : state == StatusIncidentState.SCHEDULED ? StatusIncidentState.CANCELLED : StatusIncidentState.COMPLETED;
        return postUpdate(target, bodyEn, bodyAr, actorUserId, now);
    }

    public boolean open() {
        return !state.terminal();
    }

    /** Maintenance that is running now: started explicitly, or inside its scheduled window. */
    public boolean maintenanceInProgress(Instant now) {
        if (kind != StatusIncidentKind.MAINTENANCE || !open()) {
            return false;
        }
        return state == StatusIncidentState.IN_PROGRESS
                || (!now.isBefore(scheduledStart) && now.isBefore(scheduledEnd));
    }

    /** Whether this item currently pulls its components' status down. */
    public boolean affectsStatus(Instant now) {
        return kind == StatusIncidentKind.INCIDENT ? open() : maintenanceInProgress(now);
    }

    private void requireOpen() {
        if (!open()) {
            throw new DomainException("STATUS_INCIDENT_CLOSED", "This " + kind.name().toLowerCase()
                    + " is closed; open a new one instead");
        }
    }

    private static ComponentStatus requireIncidentImpact(ComponentStatus impact) {
        if (impact == null || impact == ComponentStatus.OPERATIONAL) {
            throw new DomainException("STATUS_IMPACT_REQUIRED",
                    "An incident needs an impact of DEGRADED, PARTIAL_OUTAGE or MAJOR_OUTAGE");
        }
        return impact;
    }

    private static void validateWindow(Instant start, Instant end, Instant now) {
        if (start == null || end == null || !end.isAfter(start)) {
            throw new DomainException("STATUS_INVALID_WINDOW", "A maintenance window needs a start before its end");
        }
        if (Duration.between(start, end).compareTo(MAX_MAINTENANCE) > 0) {
            throw new DomainException("STATUS_INVALID_WINDOW", "A maintenance window can last at most 7 days");
        }
        if (!end.isAfter(now)) {
            throw new DomainException("STATUS_INVALID_WINDOW", "A maintenance window must end in the future");
        }
    }

    private static Set<StatusComponent> requireComponents(Collection<StatusComponent> components) {
        if (components == null || components.isEmpty() || components.stream().anyMatch(java.util.Objects::isNull)) {
            throw new DomainException("STATUS_COMPONENTS_REQUIRED", "Select at least one affected component");
        }
        return EnumSet.copyOf(components);
    }

    static String requireText(String value, int max, String code, String message) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new DomainException(code, message);
        }
        if (trimmed.length() > max) {
            throw new DomainException("STATUS_TEXT_TOO_LONG", "Text is limited to " + max + " characters");
        }
        return trimmed;
    }

    static String optionalText(String value, int max) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.length() > max) {
            throw new DomainException("STATUS_TEXT_TOO_LONG", "Text is limited to " + max + " characters");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }
}
