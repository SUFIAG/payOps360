package com.payops.fraud.application.port.output;

import com.payops.fraud.domain.FraudListEntry;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface FraudListRepository {

    List<FraudListEntry> all(long organizationId);

    /** Entries that have not expired at {@code now}. */
    List<FraudListEntry> active(long organizationId, Instant now);

    Optional<FraudListEntry> find(long organizationId, long id);

    /** Inserts the entry; a duplicate (same type, kind and value) raises a ConflictException. */
    FraudListEntry insert(FraudListEntry entry);

    boolean delete(long organizationId, long id);
}
