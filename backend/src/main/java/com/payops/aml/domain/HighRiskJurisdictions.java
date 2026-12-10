package com.payops.aml.domain;

import java.util.Set;
import java.util.TreeSet;

/**
 * Default high-risk jurisdictions for the HIGH_RISK_JURISDICTION rule, as ISO 3166-1 alpha-2
 * codes: the FATF "black list" (high-risk jurisdictions subject to a call for action) plus the
 * "grey list" (jurisdictions under increased monitoring), as published after the FATF plenary of
 * October 2025. FATF revises both lists three times a year (February, June, October); each
 * organisation can override the list in its AML rule settings, and this default must be reviewed
 * after every plenary.
 */
public final class HighRiskJurisdictions {

    public static final String SOURCE = "FATF public statement and increased-monitoring list, October 2025";

    /** High-risk jurisdictions subject to a call for action. */
    public static final Set<String> FATF_CALL_FOR_ACTION = Set.of("KP", "IR", "MM");

    /** Jurisdictions under increased monitoring. */
    public static final Set<String> FATF_INCREASED_MONITORING = Set.of(
            "DZ", // Algeria
            "AO", // Angola
            "BO", // Bolivia
            "BG", // Bulgaria
            "CM", // Cameroon
            "CI", // Cote d'Ivoire
            "CD", // Democratic Republic of the Congo
            "HT", // Haiti
            "KE", // Kenya
            "LA", // Lao PDR
            "LB", // Lebanon
            "MC", // Monaco
            "NA", // Namibia
            "NP", // Nepal
            "SS", // South Sudan
            "SY", // Syria
            "VE", // Venezuela
            "VN", // Vietnam
            "YE", // Yemen
            "VG"  // British Virgin Islands
    );

    private HighRiskJurisdictions() {
    }

    /** Both lists, sorted. */
    public static Set<String> defaults() {
        Set<String> all = new TreeSet<>(FATF_CALL_FOR_ACTION);
        all.addAll(FATF_INCREASED_MONITORING);
        return all;
    }
}
