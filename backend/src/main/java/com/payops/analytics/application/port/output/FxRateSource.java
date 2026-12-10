package com.payops.analytics.application.port.output;

import com.payops.analytics.domain.FxFeed;

/**
 * Market data feed of daily reference rates.
 */
public interface FxRateSource {

    /**
     * Latest published rates.
     *
     * @throws RuntimeException when the feed cannot be reached or parsed
     */
    FxFeed fetchLatest();
}
