package com.payops.connector.domain;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Locale;

/** Converts provider minor-unit amounts (cents, halalas, fils) to decimal amounts and back. */
public final class MinorUnits {

    private MinorUnits() {
    }

    public static BigDecimal toDecimal(long minor, String currency) {
        return BigDecimal.valueOf(minor, exponent(currency));
    }

    public static long toMinor(BigDecimal amount, String currency) {
        return amount.movePointRight(exponent(currency)).longValueExact();
    }

    /** ISO-4217 exponent: 2 for SAR and USD, 3 for KWD and BHD, 0 for JPY. */
    public static int exponent(String currency) {
        if (currency == null) {
            throw new IllegalArgumentException("Currency is required");
        }
        return Math.max(Currency.getInstance(currency.toUpperCase(Locale.ROOT)).getDefaultFractionDigits(), 0);
    }
}
