package com.payops.payout.domain;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/** Sums payout amounts per currency (sorted by currency code). */
public final class PayoutTotals {

    private PayoutTotals() {
    }

    public static <T> Map<String, BigDecimal> perCurrency(Collection<T> rows, Function<T, String> currency,
                                                          Function<T, BigDecimal> amount) {
        Map<String, BigDecimal> totals = new TreeMap<>();
        for (T row : rows) {
            totals.merge(currency.apply(row), amount.apply(row), BigDecimal::add);
        }
        return totals;
    }
}
