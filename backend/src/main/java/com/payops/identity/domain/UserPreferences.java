package com.payops.identity.domain;

import com.payops.shared.domain.DomainException;

import java.util.Set;

/**
 * Per-user display preferences.
 *
 * @param locale   "en" or "ar"; null means "use the organisation's default language"
 * @param calendar calendar for displayed dates
 */
public record UserPreferences(String locale, DisplayCalendar calendar) {

    public static final Set<String> SUPPORTED_LOCALES = Set.of("en", "ar");
    public static final UserPreferences DEFAULT = new UserPreferences(null, DisplayCalendar.GREGORIAN);

    public UserPreferences {
        if (locale != null && !SUPPORTED_LOCALES.contains(locale)) {
            throw new DomainException("UNSUPPORTED_LOCALE", "Language must be one of " + SUPPORTED_LOCALES);
        }
        calendar = calendar == null ? DisplayCalendar.GREGORIAN : calendar;
    }
}
