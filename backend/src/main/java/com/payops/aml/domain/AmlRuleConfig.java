package com.payops.aml.domain;

import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * One organisation's settings for one rule. Only the parameters the rule uses are kept; the
 * others are null (or empty).
 *
 * @param amountThreshold SAR amount (meaning depends on the rule, see {@link AmlRuleType})
 * @param windowHours     look-back window in hours
 * @param countThreshold  number of payments
 * @param dormantDays     days without activity
 * @param countries       ISO 3166-1 alpha-2 codes
 */
public record AmlRuleConfig(AmlRuleType type, boolean enabled, BigDecimal amountThreshold, Integer windowHours,
                            Integer countThreshold, Integer dormantDays, Set<String> countries) {

    public static final int MAX_WINDOW_HOURS = 2160; // 90 days
    public static final int MAX_COUNT = 10_000;
    public static final int MAX_DORMANT_DAYS = 3650;
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000000");
    private static final Pattern COUNTRY = Pattern.compile("[A-Z]{2}");

    public AmlRuleConfig {
        if (type == null) {
            throw new IllegalArgumentException("type is required");
        }
        Set<String> normalized = new TreeSet<>();
        if (countries != null) {
            for (String c : countries) {
                if (c != null && !c.isBlank()) {
                    normalized.add(c.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        amountThreshold = type.uses(AmlRuleType.Param.AMOUNT) ? amountThreshold : null;
        windowHours = type.uses(AmlRuleType.Param.WINDOW) ? windowHours : null;
        countThreshold = type.uses(AmlRuleType.Param.COUNT) ? countThreshold : null;
        dormantDays = type.uses(AmlRuleType.Param.DAYS) ? dormantDays : null;
        countries = type.uses(AmlRuleType.Param.COUNTRIES) ? Set.copyOf(normalized) : Set.of();
    }

    /** @throws DomainException AML_RULE_INVALID when a parameter the rule uses is missing or out of range */
    public AmlRuleConfig validated() {
        if (type.uses(AmlRuleType.Param.AMOUNT) && (amountThreshold == null || amountThreshold.signum() <= 0
                || amountThreshold.compareTo(MAX_AMOUNT) > 0)) {
            throw invalid("amountThreshold must be a positive SAR amount");
        }
        if (type.uses(AmlRuleType.Param.WINDOW) && (windowHours == null || windowHours < 1
                || windowHours > MAX_WINDOW_HOURS)) {
            throw invalid("windowHours must be between 1 and " + MAX_WINDOW_HOURS);
        }
        if (type.uses(AmlRuleType.Param.COUNT) && (countThreshold == null || countThreshold < 1
                || countThreshold > MAX_COUNT)) {
            throw invalid("countThreshold must be between 1 and " + MAX_COUNT);
        }
        if (type.uses(AmlRuleType.Param.DAYS) && (dormantDays == null || dormantDays < 1
                || dormantDays > MAX_DORMANT_DAYS)) {
            throw invalid("dormantDays must be between 1 and " + MAX_DORMANT_DAYS);
        }
        if (type.uses(AmlRuleType.Param.COUNTRIES)) {
            if (enabled && countries.isEmpty()) {
                throw invalid("countries must not be empty while the rule is enabled");
            }
            for (String c : countries) {
                if (!COUNTRY.matcher(c).matches()) {
                    throw invalid("countries must be ISO 3166-1 alpha-2 codes; '" + c + "' is not");
                }
            }
        }
        return this;
    }

    private DomainException invalid(String message) {
        return new DomainException("AML_RULE_INVALID", type + ": " + message);
    }
}
