package com.payops.analytics.application.port.input;

import com.payops.analytics.domain.FxRates;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

/**
 * Indicative FX rates: what is in force, and refreshing them from the market feed.
 */
public interface FxRateUseCase {

    FxRates.Snapshot current();

    /** Loads the most recent stored day into memory (at start-up). */
    FxRates.Snapshot loadStored();

    /**
     * Fetches, stores and applies the latest rates. {@code actor} is null for the scheduled
     * run (audited as the system on the global chain).
     *
     * @throws com.payops.shared.domain.DomainException FX_REFRESH_FAILED when the feed fails
     */
    FxRates.Snapshot refresh(Actor actor, RequestContext context);
}
