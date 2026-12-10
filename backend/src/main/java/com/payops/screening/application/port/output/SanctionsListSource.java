package com.payops.screening.application.port.output;

import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.SanctionsEntry;

import java.util.List;

/** Downloads and parses one published sanctions list. */
public interface SanctionsListSource {

    ListSource source();

    /** @throws RuntimeException when the list cannot be downloaded or parsed */
    Snapshot fetch();

    /** @param sha256 hex digest of the raw downloaded bytes, used to skip unchanged lists */
    record Snapshot(List<SanctionsEntry> entries, String sha256) {
    }
}
