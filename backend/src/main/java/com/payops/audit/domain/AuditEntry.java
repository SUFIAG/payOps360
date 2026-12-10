package com.payops.audit.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.TreeMap;

/**
 * Immutable audit record. Entries of one tenant form a chain: each entry's seal covers
 * its own content and the previous entry's seal, so any modification or deletion breaks
 * verification. New entries are sealed with HMAC-SHA256 under a secret key (see the
 * {@code AuditSealer} port): someone with database write access but without the key
 * cannot recompute a valid chain. Rows written before V6 carry a plain SHA-256 hash.
 */
public record AuditEntry(
        Long organizationId,
        Long actorUserId,
        String actorEmail,
        AuditAction action,
        String resourceType,
        String resourceId,
        AuditOutcome outcome,
        String ipAddress,
        String userAgent,
        Map<String, String> details,
        Instant occurredAt) {

    public AuditEntry {
        details = details == null ? Map.of() : Map.copyOf(details);
        // PostgreSQL keeps microseconds and rounds anything finer. Truncating here makes the
        // sealed value equal to the stored one (an Instant of ...56.4779996 would otherwise
        // seal as millisecond 477 but read back as ...56.478000, millisecond 478).
        occurredAt = occurredAt == null ? null : occurredAt.truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * Rows written before {@link #occurredAt} was truncated may have been sealed with the
     * millisecond just before the stored one, when the database rounded sub-microsecond time
     * up across a millisecond boundary. That can only produce a stored time on an exact
     * millisecond, so only then is the alternative canonical form returned; otherwise null.
     */
    public String canonicalBeforeRounding(String previousHash) {
        if (occurredAt == null || occurredAt.getNano() % 1_000_000 != 0) {
            return null;
        }
        return new AuditEntry(organizationId, actorUserId, actorEmail, action, resourceType, resourceId, outcome,
                ipAddress, userAgent, details, occurredAt.minusMillis(1)).canonical(previousHash);
    }

    /** The exact text that is sealed: previous seal plus every stored field, in a fixed order. */
    public String canonical(String previousHash) {
        return String.join("|",
                String.valueOf(previousHash),
                String.valueOf(organizationId),
                String.valueOf(actorUserId),
                String.valueOf(actorEmail),
                action.name(),
                String.valueOf(resourceType),
                String.valueOf(resourceId),
                outcome.name(),
                String.valueOf(ipAddress),
                new TreeMap<>(details).toString(),
                String.valueOf(occurredAt.toEpochMilli()));
    }
}
