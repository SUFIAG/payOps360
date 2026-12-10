package com.payops.ops.application.port.output;

import com.payops.ops.domain.StatusIncident;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Platform-level status items (no tenant column, no row-level security; see V22). */
public interface StatusIncidentRepository {

    /** Inserts a new item or updates an existing one (optimistic lock on version), and appends new updates. */
    StatusIncident save(StatusIncident incident);

    Optional<StatusIncident> findByPublicId(UUID publicId);

    /** Open items, plus closed ones resolved at or after {@code resolvedSince}. */
    List<StatusIncident> findOpenOrResolvedSince(Instant resolvedSince);

    /** Newest first, at most {@code limit}. */
    List<StatusIncident> findAll(int limit);
}
