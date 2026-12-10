package com.payops.fraud.domain;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * The facts of one payment that the rules look at.
 *
 * @param cardBin     first 6-8 digits of the card, when the merchant supplies them
 * @param emailDomain domain of the customer's e-mail address, lower case, when supplied
 * @param modelScore  the risk model's 0-100 score
 * @param localHour   hour of day (0-23) in the organisation's time zone
 */
public record FraudSubject(String customerRef, BigDecimal amount, String currency, String country, String cardBin,
                           String emailDomain, int modelScore, int localHour) {

    public FraudSubject {
        currency = currency == null ? null : currency.toUpperCase(Locale.ROOT);
        country = country == null || country.isBlank() ? null : country.toUpperCase(Locale.ROOT);
        cardBin = cardBin == null || cardBin.isBlank() ? null : cardBin.trim();
        emailDomain = emailDomain == null || emailDomain.isBlank() ? null : emailDomain.trim().toLowerCase(Locale.ROOT);
    }

    /** The domain part of an e-mail address, or null. */
    public static String domainOf(String email) {
        if (email == null) {
            return null;
        }
        int at = email.lastIndexOf('@');
        return at < 0 || at == email.length() - 1 ? null : email.substring(at + 1).trim().toLowerCase(Locale.ROOT);
    }
}
