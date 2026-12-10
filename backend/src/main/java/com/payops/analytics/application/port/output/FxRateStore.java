package com.payops.analytics.application.port.output;

import com.payops.analytics.domain.FxFeed;

import java.time.Instant;
import java.util.Optional;

/**
 * Stored daily rates (global, not tenant data).
 */
public interface FxRateStore {

    /** Inserts or replaces the rates of {@code feed.asOf()}. */
    void save(FxFeed feed, Instant fetchedAt);

    /** Rates of the most recent stored day, if any. */
    Optional<FxFeed> latest();
}
