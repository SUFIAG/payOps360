package com.payops.ops.domain;

import com.payops.shared.domain.DomainException;

import java.time.Instant;

/**
 * An operator's manual status for one component. It replaces the probe result (so a
 * flapping probe can be silenced, or an outage the probes cannot see can be shown) until
 * it is removed or expires. Open incidents still pull the status down on top of it.
 */
public record ComponentOverride(StatusComponent component, ComponentStatus status, String reasonEn, String reasonAr,
                                Instant expiresAt, Long setBy, Instant setAt) {

    public static final int MAX_REASON = 500;

    public static ComponentOverride set(StatusComponent component, ComponentStatus status, String reasonEn,
                                        String reasonAr, Instant expiresAt, long actorUserId, Instant now) {
        if (component == null || status == null) {
            throw new DomainException("STATUS_OVERRIDE_INVALID", "component and status are required");
        }
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw new DomainException("STATUS_OVERRIDE_INVALID", "expiresAt must be in the future");
        }
        return new ComponentOverride(component, status,
                StatusIncident.requireText(reasonEn, MAX_REASON, "STATUS_OVERRIDE_REASON_REQUIRED",
                        "An English reason is required"),
                StatusIncident.optionalText(reasonAr, MAX_REASON), expiresAt, actorUserId, now);
    }

    public boolean effective(Instant now) {
        return expiresAt == null || now.isBefore(expiresAt);
    }
}
