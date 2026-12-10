package com.payops.screening.application.service;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @param matchThreshold    minimum similarity (0..1) for a name to count as a potential match
 * @param highRiskCountries ISO-3166 alpha-2 codes whose payments always need review
 */
public record ScreeningSettings(double matchThreshold, Set<String> highRiskCountries) {

    public ScreeningSettings {
        if (matchThreshold <= 0 || matchThreshold > 1) {
            throw new IllegalArgumentException("payops.screening.match-threshold must be in (0, 1]");
        }
        highRiskCountries = highRiskCountries == null ? Set.of() : highRiskCountries.stream()
                .filter(c -> c != null && !c.isBlank())
                .map(c -> c.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }
}
