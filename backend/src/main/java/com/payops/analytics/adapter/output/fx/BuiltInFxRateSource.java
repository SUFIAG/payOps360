package com.payops.analytics.adapter.output.fx;

import com.payops.analytics.application.port.output.FxRateSource;
import com.payops.analytics.domain.FxFeed;
import com.payops.analytics.domain.FxRates;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Offline feed returning the built-in table, dated today (UTC). Used by the test profile and
 * by air-gapped installations ({@code payops.fx.provider=BUILT_IN}).
 */
public class BuiltInFxRateSource implements FxRateSource {

    private final Clock clock;

    public BuiltInFxRateSource(Clock clock) {
        this.clock = clock;
    }

    @Override
    public FxFeed fetchLatest() {
        return new FxFeed(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC), FxRates.builtIn(), FxRates.BUILT_IN);
    }
}
