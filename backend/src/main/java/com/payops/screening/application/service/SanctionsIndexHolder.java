package com.payops.screening.application.service;

import com.payops.screening.domain.SanctionsIndex;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** The current in-memory index; swapped atomically after every reload. */
@Component
public class SanctionsIndexHolder {

    private record State(SanctionsIndex index, long versionId, Instant loadedAt) {
    }

    private volatile State state = new State(SanctionsIndex.empty(), -1, null);

    public SanctionsIndex index() {
        return state.index();
    }

    /** Newest applied list version the index was built from; -1 before the first load. */
    public long versionId() {
        return state.versionId();
    }

    public Instant loadedAt() {
        return state.loadedAt();
    }

    void replace(SanctionsIndex index, long versionId, Instant loadedAt) {
        state = new State(index, versionId, loadedAt);
    }
}
