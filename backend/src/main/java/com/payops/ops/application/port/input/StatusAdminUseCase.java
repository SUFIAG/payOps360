package com.payops.ops.application.port.input;

import com.payops.ops.domain.ComponentOverride;
import com.payops.ops.domain.ComponentStatus;
import com.payops.ops.domain.PlatformStatus;
import com.payops.ops.domain.StatusComponent;
import com.payops.ops.domain.StatusIncident;
import com.payops.ops.domain.StatusIncidentKind;
import com.payops.ops.domain.StatusIncidentState;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Status-page management. Every method requires the caller to belong to the platform operator
 * organisation (the controller additionally requires OPS_MANAGE).
 */
public interface StatusAdminUseCase {

    /** Whether this caller may manage the status page (drives the console UI). */
    boolean isPlatformOperator(Actor actor);

    /** Fresh status (bypasses the public cache) with probe details and overrides. */
    PlatformStatus liveStatus(Actor actor);

    List<StatusIncident> list(Actor actor, boolean includeClosed);

    StatusIncident create(Actor actor, CreateCommand command, RequestContext context);

    StatusIncident edit(Actor actor, UUID id, EditCommand command, RequestContext context);

    StatusIncident postUpdate(Actor actor, UUID id, UpdateCommand command, RequestContext context);

    StatusIncident resolve(Actor actor, UUID id, String bodyEn, String bodyAr, RequestContext context);

    ComponentOverride setOverride(Actor actor, StatusComponent component, OverrideCommand command,
                                  RequestContext context);

    void clearOverride(Actor actor, StatusComponent component, RequestContext context);

    record CreateCommand(StatusIncidentKind kind, StatusIncidentState state, String titleEn, String titleAr,
                         ComponentStatus impact, Set<StatusComponent> components, Instant scheduledStart,
                         Instant scheduledEnd, String messageEn, String messageAr) {
    }

    /** Null fields stay unchanged. */
    record EditCommand(String titleEn, String titleAr, ComponentStatus impact, Set<StatusComponent> components,
                       Instant scheduledStart, Instant scheduledEnd) {
    }

    record UpdateCommand(StatusIncidentState state, String messageEn, String messageAr) {
    }

    record OverrideCommand(ComponentStatus status, String reasonEn, String reasonAr, Instant expiresAt) {
    }
}
