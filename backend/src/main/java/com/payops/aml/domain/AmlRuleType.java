package com.payops.aml.domain;

import com.payops.shared.domain.Severity;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Set;

/**
 * The AML monitoring rules, modelled on SAMA's AML/CTF rules for financial institutions: large
 * and structured cash-like movements around the SAR 60,000 reporting threshold, unusual velocity,
 * exposure to high-risk jurisdictions, funds moved in and straight back out, round-amount
 * patterns, dormant customers that suddenly transact, and sanctions screening hits. All amounts
 * are in SAR (payments in other currencies are converted at the platform FX rate).
 */
public enum AmlRuleType {

    /** Several payments just under the reporting threshold (at least 90% of it) within the window. */
    STRUCTURING(Severity.HIGH, EnumSet.of(Param.AMOUNT, Param.WINDOW, Param.COUNT),
            new BigDecimal("60000"), 24, 3, null),
    /** One payment at or above the threshold. */
    LARGE_TRANSACTION(Severity.MEDIUM, EnumSet.of(Param.AMOUNT), new BigDecimal("60000"), null, null, null),
    /** At least COUNT payments, or a total of at least AMOUNT, within the window. */
    HIGH_VELOCITY(Severity.MEDIUM, EnumSet.of(Param.AMOUNT, Param.WINDOW, Param.COUNT),
            new BigDecimal("100000"), 1, 10, null),
    /** Counterparty country on the configured list (default: FATF black and grey lists). */
    HIGH_RISK_JURISDICTION(Severity.HIGH, EnumSet.of(Param.COUNTRIES), null, null, null, null),
    /** A payment of at least AMOUNT refunded within the window: funds in and straight back out. */
    RAPID_IN_OUT(Severity.HIGH, EnumSet.of(Param.AMOUNT, Param.WINDOW), new BigDecimal("10000"), 24, null, null),
    /** At least COUNT payments of whole thousands (each at least AMOUNT) within the window. */
    ROUND_AMOUNTS(Severity.LOW, EnumSet.of(Param.AMOUNT, Param.WINDOW, Param.COUNT),
            new BigDecimal("5000"), 72, 3, null),
    /** A payment of at least AMOUNT from a customer with no activity for DAYS days. */
    DORMANT_REACTIVATION(Severity.MEDIUM, EnumSet.of(Param.AMOUNT, Param.DAYS), new BigDecimal("20000"), null, null,
            180),
    /** The payment's counterparty has a potential or confirmed sanctions screening match. */
    SANCTIONS_HIT(Severity.HIGH, EnumSet.noneOf(Param.class), null, null, null, null);

    /** The settings a rule uses. */
    public enum Param { AMOUNT, WINDOW, COUNT, DAYS, COUNTRIES }

    private final Severity severity;
    private final Set<Param> params;
    private final BigDecimal defaultAmount;
    private final Integer defaultWindowHours;
    private final Integer defaultCount;
    private final Integer defaultDormantDays;

    AmlRuleType(Severity severity, Set<Param> params, BigDecimal defaultAmount, Integer defaultWindowHours,
                Integer defaultCount, Integer defaultDormantDays) {
        this.severity = severity;
        this.params = params;
        this.defaultAmount = defaultAmount;
        this.defaultWindowHours = defaultWindowHours;
        this.defaultCount = defaultCount;
        this.defaultDormantDays = defaultDormantDays;
    }

    public Severity severity() {
        return severity;
    }

    public Set<Param> params() {
        return EnumSet.copyOf(params.isEmpty() ? EnumSet.noneOf(Param.class) : params);
    }

    public boolean uses(Param param) {
        return params.contains(param);
    }

    /** Built-in settings, used until an organisation saves its own. */
    public AmlRuleConfig defaults() {
        return new AmlRuleConfig(this, true, defaultAmount, defaultWindowHours, defaultCount, defaultDormantDays,
                uses(Param.COUNTRIES) ? HighRiskJurisdictions.defaults() : Set.of());
    }

    /** Rules that look at several payments of the customer; they alert at most once per window. */
    public boolean aggregate() {
        return this == STRUCTURING || this == HIGH_VELOCITY || this == ROUND_AMOUNTS;
    }
}
