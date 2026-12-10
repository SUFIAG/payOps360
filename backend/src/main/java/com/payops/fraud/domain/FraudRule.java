package com.payops.fraud.domain;

import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One configurable fraud rule. Which parameters apply depends on {@link #type()}; the compact
 * constructor validates and normalises them.
 *
 * @param id            stable key of the rule within the organisation's rule sets
 * @param weight        score added when the rule fires (0-1000)
 * @param threshold     count, amount or model score limit (see {@link FraudRuleType})
 * @param windowMinutes velocity window
 * @param currency      for amount rules: only payments in this currency are checked; null = any currency
 * @param values        list for the *_IN_LIST rules; tolerated extra currencies for CURRENCY_MISMATCH
 */
public record FraudRule(String id, String name, FraudRuleType type, int weight, boolean enabled, RuleMode mode,
                        BigDecimal threshold, Integer windowMinutes, String currency, List<String> values,
                        Integer startHour, Integer endHour) {

    public static final int MAX_WEIGHT = 1000;
    public static final int MAX_WINDOW_MINUTES = 30 * 24 * 60;
    public static final int MAX_VALUES = 500;
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,40}$");
    private static final Pattern COUNTRY = Pattern.compile("^[A-Z]{2}$");
    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");
    private static final Pattern BIN = Pattern.compile("^\\d{4,8}$");

    public FraudRule {
        if (id == null || !ID.matcher(id).matches()) {
            throw invalid("Rule id must be 1-40 letters, digits, '-' or '_'");
        }
        if (name == null || name.isBlank() || name.length() > 100) {
            throw invalid("Rule name is required (max 100 characters)");
        }
        name = name.trim();
        if (type == null) {
            throw invalid("Rule type is required");
        }
        if (weight < 0 || weight > MAX_WEIGHT) {
            throw invalid("Rule weight must be between 0 and " + MAX_WEIGHT);
        }
        mode = mode == null ? RuleMode.ACTIVE : mode;
        currency = currency == null || currency.isBlank() ? null : currency.trim().toUpperCase(Locale.ROOT);
        if (currency != null && !CURRENCY.matcher(currency).matches()) {
            throw invalid("Currency must be an ISO 4217 code");
        }
        if (type.needsThreshold()) {
            if (threshold == null || threshold.signum() <= 0) {
                throw invalid(type + " needs a positive threshold");
            }
            if (type == FraudRuleType.MODEL_SCORE_ABOVE && threshold.compareTo(BigDecimal.valueOf(100)) > 0) {
                throw invalid("Model score threshold must be between 1 and 100");
            }
            if (type == FraudRuleType.VELOCITY_COUNT && threshold.stripTrailingZeros().scale() > 0) {
                throw invalid("Velocity count threshold must be a whole number");
            }
        } else {
            threshold = null;
        }
        if (type.needsWindow()) {
            if (windowMinutes == null || windowMinutes < 1 || windowMinutes > MAX_WINDOW_MINUTES) {
                throw invalid(type + " needs a window between 1 and " + MAX_WINDOW_MINUTES + " minutes");
            }
        } else {
            windowMinutes = null;
        }
        values = normalise(type, values);
        if (type.needsValues() && values.isEmpty()) {
            throw invalid(type + " needs at least one value");
        }
        if (type == FraudRuleType.UNUSUAL_HOUR) {
            if (startHour == null || endHour == null || startHour < 0 || startHour > 23 || endHour < 0
                    || endHour > 23 || startHour.equals(endHour)) {
                throw invalid("UNUSUAL_HOUR needs distinct start and end hours between 0 and 23");
            }
        } else {
            startHour = null;
            endHour = null;
        }
    }

    private static List<String> normalise(FraudRuleType type, List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        if (raw.size() > MAX_VALUES) {
            throw invalid("A rule can hold at most " + MAX_VALUES + " values");
        }
        List<String> cleaned = raw.stream().filter(v -> v != null && !v.isBlank()).map(String::trim)
                .map(v -> type == FraudRuleType.CUSTOMER_IN_LIST ? v : v.toUpperCase(Locale.ROOT)).distinct().toList();
        for (String v : cleaned) {
            boolean ok = switch (type) {
                case COUNTRY_IN_LIST -> COUNTRY.matcher(v).matches();
                case BIN_IN_LIST -> BIN.matcher(v).matches();
                case CURRENCY_MISMATCH -> CURRENCY.matcher(v).matches();
                case CUSTOMER_IN_LIST -> v.length() <= 100;
                default -> true;
            };
            if (!ok) {
                throw invalid("Invalid value '" + v + "' for " + type);
            }
        }
        return type.needsValues() || type == FraudRuleType.CURRENCY_MISMATCH ? cleaned : List.of();
    }

    private static DomainException invalid(String message) {
        return new DomainException("INVALID_RULE", message);
    }
}
