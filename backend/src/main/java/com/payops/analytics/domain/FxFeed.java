package com.payops.analytics.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

/**
 * One day of reference rates, expressed as units of each currency per 1 USD.
 *
 * @param asOf   reference date published by the source
 * @param perUsd units per 1 USD, scale 6
 * @param source short source label, e.g. {@code ECB}
 */
public record FxFeed(LocalDate asOf, Map<String, BigDecimal> perUsd, String source) {

    public static final int SCALE = 6;

    public FxFeed {
        perUsd = Map.copyOf(perUsd);
    }

    /**
     * Converts rates quoted against EUR (units of X per 1 EUR, as the ECB publishes them) to
     * units per 1 USD: perUsd(X) = eurRate(X) / eurRate(USD), and perUsd(EUR) = 1 / eurRate(USD).
     * Non-positive quotes are dropped.
     *
     * @throws IllegalArgumentException when the USD quote is missing or not positive
     */
    public static FxFeed fromEurBase(LocalDate asOf, Map<String, BigDecimal> perEur, String source) {
        BigDecimal usdPerEur = perEur.get("USD");
        if (usdPerEur == null || usdPerEur.signum() <= 0) {
            throw new IllegalArgumentException("The feed has no usable USD quote");
        }
        Map<String, BigDecimal> perUsd = new TreeMap<>();
        perEur.forEach((code, rate) -> {
            if (rate != null && rate.signum() > 0 && !"USD".equals(code)) {
                perUsd.put(code, rate.divide(usdPerEur, SCALE, RoundingMode.HALF_UP));
            }
        });
        perUsd.put("EUR", BigDecimal.ONE.divide(usdPerEur, SCALE, RoundingMode.HALF_UP));
        perUsd.put("USD", BigDecimal.ONE.setScale(SCALE));
        return new FxFeed(asOf, perUsd, source);
    }
}
