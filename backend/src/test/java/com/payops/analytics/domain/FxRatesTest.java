package com.payops.analytics.domain;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FxRatesTest {

    @AfterEach
    void restore() {
        FxRates.reset();
    }

    @Test
    void startsWithTheBuiltInTable() {
        FxRates.Snapshot s = FxRates.snapshot();
        assertThat(s.source()).isEqualTo(FxRates.BUILT_IN);
        assertThat(s.asOf()).isNull();
        assertThat(s.perUsd()).containsEntry("EUR", new BigDecimal("0.92"));
    }

    @Test
    void applyOverridesOnlyTheCurrenciesPresentAndKeepsPegs() {
        Map<String, BigDecimal> feed = new HashMap<>();
        feed.put("EUR", new BigDecimal("0.95"));
        feed.put("SAR", new BigDecimal("3.80"));
        feed.put("AED", new BigDecimal("4"));
        feed.put("USD", new BigDecimal("2"));
        feed.put("GBP", BigDecimal.ZERO);
        feed.put("INR", new BigDecimal("-1"));
        feed.put("JPY", new BigDecimal("150.5"));
        feed.put("X'; DROP", new BigDecimal("1"));
        feed.put("CHF", null);
        Instant asOf = Instant.parse("2026-12-04T15:00:00Z");

        FxRates.Snapshot s = FxRates.apply(feed, asOf, "ECB");

        assertThat(s.asOf()).isEqualTo(asOf);
        assertThat(s.source()).isEqualTo("ECB");
        assertThat(s.perUsd())
                .containsEntry("EUR", new BigDecimal("0.95"))
                .containsEntry("JPY", new BigDecimal("150.5"))
                .containsEntry("SAR", new BigDecimal("3.75"))
                .containsEntry("AED", new BigDecimal("3.6725"))
                .containsEntry("USD", BigDecimal.ONE)
                .containsEntry("GBP", new BigDecimal("0.79"))
                .containsEntry("INR", new BigDecimal("83.5"))
                .containsEntry("PKR", new BigDecimal("280"))
                .doesNotContainKey("X'; DROP")
                .doesNotContainKey("CHF");
        assertThat(FxRates.toUsd(new BigDecimal("95"), "EUR")).isEqualByComparingTo("100.00");
    }

    @Test
    void sqlIsBuiltFromTheRatesInForceNow() {
        assertThat(FxRates.sqlToUsd("amount", "currency")).contains("WHEN 'EUR' THEN 0.92");
        FxRates.apply(Map.of("EUR", new BigDecimal("0.9")), Instant.now(), "ECB");
        assertThat(FxRates.sqlToUsd("amount", "currency")).contains("WHEN 'EUR' THEN 0.9 ").doesNotContain("0.92");
    }

    @Test
    void eurBasedQuotesAreConvertedToPerUsd() {
        FxFeed feed = FxFeed.fromEurBase(LocalDate.of(2026, 12, 4), Map.of(
                "USD", new BigDecimal("1.0500"),
                "GBP", new BigDecimal("0.8400"),
                "JPY", new BigDecimal("157.50"),
                "ZAR", BigDecimal.ZERO), "ECB");

        assertThat(feed.perUsd())
                .containsEntry("USD", new BigDecimal("1.000000"))
                .containsEntry("EUR", new BigDecimal("0.952381"))
                .containsEntry("GBP", new BigDecimal("0.800000"))
                .containsEntry("JPY", new BigDecimal("150.000000"))
                .doesNotContainKey("ZAR");
    }

    @Test
    void feedWithoutUsdIsRejected() {
        assertThatThrownBy(() -> FxFeed.fromEurBase(LocalDate.now(), Map.of("GBP", BigDecimal.ONE), "ECB"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
