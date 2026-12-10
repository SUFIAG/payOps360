package com.payops.analytics.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Indicative FX rates (units of currency per 1 USD) used only to aggregate multi-currency
 * volume on dashboards, risk scoring and incident impact. Never used for settlement.
 * <p>
 * The rates live in one immutable snapshot that is swapped atomically. It starts as a
 * built-in table and is replaced by daily reference rates (see {@link #apply}). Callers
 * must not cache values derived from it: SQL fragments are built per query.
 */
public final class FxRates {

    /** Source label of the built-in table. */
    public static final String BUILT_IN = "BUILT_IN";

    /** Currencies pegged to USD: never overridden by a market feed. */
    private static final Map<String, BigDecimal> PEGS = Map.of(
            "USD", BigDecimal.ONE,
            "SAR", new BigDecimal("3.75"),
            "AED", new BigDecimal("3.6725"));

    private static final Map<String, BigDecimal> FALLBACK = Map.ofEntries(
            Map.entry("USD", new BigDecimal("1")),
            Map.entry("EUR", new BigDecimal("0.92")),
            Map.entry("GBP", new BigDecimal("0.79")),
            Map.entry("SAR", new BigDecimal("3.75")),
            Map.entry("AED", new BigDecimal("3.6725")),
            Map.entry("PKR", new BigDecimal("280")),
            Map.entry("INR", new BigDecimal("83.5")),
            Map.entry("PHP", new BigDecimal("57")),
            Map.entry("BDT", new BigDecimal("118")),
            Map.entry("EGP", new BigDecimal("48")),
            Map.entry("NGN", new BigDecimal("1500")),
            Map.entry("MXN", new BigDecimal("17.5")),
            Map.entry("KES", new BigDecimal("129")));

    /**
     * @param perUsd units of each currency per 1 USD
     * @param asOf   reference time of the rates (null for the built-in table)
     * @param source where the rates came from, e.g. {@code ECB} or {@link #BUILT_IN}
     */
    public record Snapshot(Map<String, BigDecimal> perUsd, Instant asOf, String source) {
        public Snapshot {
            perUsd = Map.copyOf(perUsd);
        }
    }

    private static volatile Snapshot current = new Snapshot(FALLBACK, null, BUILT_IN);

    private FxRates() {
    }

    public static Snapshot snapshot() {
        return current;
    }

    /**
     * Overrides the currencies present in {@code perUsd}; every other currency keeps its
     * current rate. Pegged currencies (USD, SAR, AED), codes that are not three letters and
     * missing or non-positive values are ignored.
     *
     * @return the snapshot now in force
     */
    public static synchronized Snapshot apply(Map<String, BigDecimal> perUsd, Instant asOf, String source) {
        Map<String, BigDecimal> merged = new TreeMap<>(current.perUsd());
        if (perUsd != null) {
            perUsd.forEach((code, rate) -> {
                if (code == null || rate == null || rate.signum() <= 0) {
                    return;
                }
                String upper = code.trim().toUpperCase(Locale.ROOT);
                // Codes end up inside SQL text (sqlToUsd), so only plain ISO-4217 shapes are accepted.
                if (upper.matches("[A-Z]{3}") && !PEGS.containsKey(upper)) {
                    merged.put(upper, rate);
                }
            });
        }
        merged.putAll(PEGS);
        current = new Snapshot(merged, asOf, source);
        return current;
    }

    /** The built-in table (units per 1 USD), sorted by code. */
    public static Map<String, BigDecimal> builtIn() {
        return new TreeMap<>(FALLBACK);
    }

    /** Restores the built-in table. */
    public static synchronized void reset() {
        current = new Snapshot(FALLBACK, null, BUILT_IN);
    }

    /** Units of each currency per 1 USD (indicative, for display only), sorted by code. */
    public static Map<String, BigDecimal> perUsd() {
        return new TreeMap<>(current.perUsd());
    }

    public static BigDecimal toUsd(BigDecimal amount, String currency) {
        BigDecimal rate = currency == null ? null : current.perUsd().get(currency);
        if (rate == null || amount == null) {
            return BigDecimal.ZERO;
        }
        return amount.divide(rate, 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal fromUsd(BigDecimal usd, String currency) {
        BigDecimal rate = currency == null ? BigDecimal.ONE : current.perUsd().getOrDefault(currency, BigDecimal.ONE);
        return usd.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * SQL CASE expression converting {@code amount} in {@code currency} to USD at the rates in
     * force now. Build it per query, never keep it in a constant.
     */
    public static String sqlToUsd(String amountColumn, String currencyColumn) {
        StringBuilder sb = new StringBuilder("(").append(amountColumn).append(" / CASE ").append(currencyColumn);
        new TreeMap<>(current.perUsd()).forEach((code, rate) ->
                sb.append(" WHEN '").append(code).append("' THEN ").append(rate.toPlainString()));
        return sb.append(" ELSE 1 END)").toString();
    }
}
