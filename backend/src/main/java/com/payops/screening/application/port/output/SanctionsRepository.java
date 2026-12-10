package com.payops.screening.application.port.output;

import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.ListVersion;
import com.payops.screening.domain.SanctionsEntry;

import java.util.List;
import java.util.Optional;

/** Global sanctions reference data (not tenant scoped). */
public interface SanctionsRepository {

    /** Atomically replaces every entry of {@code version.source()} and records the version. */
    void replaceEntries(ListVersion version, List<SanctionsEntry> entries);

    void recordVersion(ListVersion version);

    int countEntries(ListSource source);

    Optional<ListVersion> latestVersion(ListSource source);

    Optional<ListVersion> lastApplied(ListSource source);

    /** Id of the newest APPLIED version of any list, 0 when none. */
    long latestAppliedVersionId();

    List<SanctionsEntry> loadAll();
}
