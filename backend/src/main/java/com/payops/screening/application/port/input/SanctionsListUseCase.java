package com.payops.screening.application.port.input;

import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.ListVersion;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;

/** Loading and refreshing of the sanctions lists. */
public interface SanctionsListUseCase {

    /** Status of every list: loaded entries, latest refresh attempt, last applied version. */
    Overview overview();

    /** Downloads every list now, on behalf of an operator. */
    List<RefreshOutcome> refresh(Actor actor, RequestContext context);

    /** Downloads every list now, from the scheduler. */
    List<RefreshOutcome> refreshScheduled();

    /** Rebuilds the in-memory index from the database. @return entries loaded */
    int reloadIndex();

    /** Rebuilds the index when another instance applied a newer list. @return true if reloaded */
    boolean syncIndex();

    record Overview(List<ListStatus> lists, int indexedEntries, int indexedNames, Instant indexLoadedAt) {
    }

    record ListStatus(ListSource source, int entryCount, ListVersion latestAttempt, ListVersion lastApplied) {
    }

    record RefreshOutcome(ListSource source, ListVersion.Status status, int entryCount, int previousCount,
                          String message) {
    }
}
