package com.payops.identity.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.UUID;

public record Organization(Long id, UUID publicId, String name, String slug, boolean mfaRequired,
                           boolean aiEnabled, String baseCurrency, String timeZone, String defaultLocale) {

    private static final int MAX_SLUG_BASE = 60;
    /** Regional defaults for new tenants: the product's home market is Saudi Arabia. */
    public static final String DEFAULT_TIME_ZONE = "Asia/Riyadh";
    public static final String DEFAULT_LOCALE = "en";

    public Organization {
        timeZone = timeZone == null || timeZone.isBlank() ? DEFAULT_TIME_ZONE : timeZone;
        defaultLocale = defaultLocale == null || defaultLocale.isBlank() ? DEFAULT_LOCALE : defaultLocale;
    }

    public Organization(Long id, UUID publicId, String name, String slug, boolean mfaRequired, boolean aiEnabled,
                        String baseCurrency) {
        this(id, publicId, name, slug, mfaRequired, aiEnabled, baseCurrency, DEFAULT_TIME_ZONE, DEFAULT_LOCALE);
    }

    public Organization withRegionalSettings(String newBaseCurrency, String newTimeZone, String newDefaultLocale) {
        return new Organization(id, publicId, name, slug, mfaRequired, aiEnabled, newBaseCurrency, newTimeZone,
                newDefaultLocale);
    }

    /** URL-friendly identifier derived from the name, e.g. "Acme Payments Ltd." → "acme-payments-ltd". */
    public static String slugify(String name) {
        String ascii = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+|-+$)", "");
        if (ascii.length() > MAX_SLUG_BASE) {
            ascii = ascii.substring(0, MAX_SLUG_BASE).replaceAll("-+$", "");
        }
        return ascii.isEmpty() ? "org" : ascii;
    }
}
