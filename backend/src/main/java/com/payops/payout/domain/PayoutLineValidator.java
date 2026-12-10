package com.payops.payout.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Validates and normalises payout rows. Collects every problem of a row instead of stopping at the first. */
public final class PayoutLineValidator {

    public static final String DEFAULT_CURRENCY = "SAR";
    public static final int MAX_NAME = 140;
    public static final int MAX_REFERENCE = 35;
    /** NUMERIC(19,4) leaves 15 integer digits. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999999");
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    private PayoutLineValidator() {
    }

    public record Result(ValidatedLine line, List<RowError> errors) {

        public boolean valid() {
            return errors.isEmpty();
        }
    }

    public static Result validate(PayoutLine in) {
        int row = in.row();
        List<RowError> errors = new ArrayList<>();

        String name = collapse(in.name());
        if (name == null) {
            errors.add(new RowError(row, "name", "NAME_REQUIRED", "The beneficiary name is required"));
        } else if (name.length() > MAX_NAME) {
            errors.add(new RowError(row, "name", "NAME_TOO_LONG", "The beneficiary name is longer than 140 characters"));
        }

        Optional<Iban.Problem> ibanProblem = Iban.problem(in.iban());
        Iban iban = null;
        if (ibanProblem.isPresent()) {
            errors.add(new RowError(row, "iban", ibanProblem.get().code(), ibanProblem.get().message()));
        } else {
            iban = Iban.parse(in.iban());
        }

        String country = upper(in.country());
        if (country == null) {
            country = iban == null ? null : iban.countryCode();
        } else if (country.length() != 2 || !COUNTRIES.contains(country)) {
            errors.add(new RowError(row, "country", "COUNTRY_INVALID", "Use an ISO 3166 two-letter country code"));
        }

        String currency = upper(in.currency());
        if (currency == null) {
            currency = DEFAULT_CURRENCY;
        }
        Currency iso = null;
        try {
            iso = currency.length() == 3 ? Currency.getInstance(currency) : null;
        } catch (IllegalArgumentException e) {
            iso = null;
        }
        if (iso == null) {
            errors.add(new RowError(row, "currency", "CURRENCY_INVALID", "Use an ISO 4217 currency code such as SAR"));
        }

        BigDecimal amount = null;
        String rawAmount = in.amount() == null ? null : in.amount().trim();
        if (rawAmount == null || rawAmount.isEmpty()) {
            errors.add(new RowError(row, "amount", "AMOUNT_REQUIRED", "The amount is required"));
        } else {
            try {
                amount = new BigDecimal(rawAmount);
            } catch (NumberFormatException e) {
                errors.add(new RowError(row, "amount", "AMOUNT_INVALID", "The amount is not a number (use 1250.50)"));
            }
            if (amount != null) {
                if (amount.signum() <= 0) {
                    errors.add(new RowError(row, "amount", "AMOUNT_NOT_POSITIVE", "The amount must be greater than zero"));
                    amount = null;
                } else if (amount.compareTo(MAX_AMOUNT) > 0) {
                    errors.add(new RowError(row, "amount", "AMOUNT_TOO_LARGE", "The amount is too large"));
                    amount = null;
                } else if (iso != null && amount.stripTrailingZeros().scale() > Math.max(iso.getDefaultFractionDigits(), 0)) {
                    errors.add(new RowError(row, "amount", "AMOUNT_SCALE", currency + " amounts allow at most "
                            + Math.max(iso.getDefaultFractionDigits(), 0) + " decimal places"));
                    amount = null;
                }
            }
        }

        String email = trim(in.email());
        if (email != null && (email.length() > 320 || !EMAIL.matcher(email).matches())) {
            errors.add(new RowError(row, "email", "EMAIL_INVALID", "The email address is not valid"));
        }
        String reference = collapse(in.reference());
        if (reference != null && reference.length() > MAX_REFERENCE) {
            errors.add(new RowError(row, "reference", "REFERENCE_TOO_LONG", "The reference is longer than 35 characters"));
        }

        if (!errors.isEmpty()) {
            return new Result(null, List.copyOf(errors));
        }
        int digits = Math.max(iso.getDefaultFractionDigits(), 0);
        PayoutDetails details = new PayoutDetails(name, iban.value(), country, currency, email, reference);
        return new Result(new ValidatedLine(row, in.beneficiaryId(), details, amount.setScale(digits),
                iban.bankName()), List.of());
    }

    static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static String collapse(String value) {
        String t = trim(value);
        return t == null ? null : t.replaceAll("\\s+", " ");
    }

    static String upper(String value) {
        String t = trim(value);
        return t == null ? null : t.toUpperCase(Locale.ROOT);
    }
}
