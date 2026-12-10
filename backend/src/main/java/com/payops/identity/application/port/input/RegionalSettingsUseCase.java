package com.payops.identity.application.port.input;

import com.payops.identity.domain.DisplayCalendar;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

/**
 * Language, calendar, time zone and currency: the user's own display preferences and the
 * organisation's regional defaults.
 */
public interface RegionalSettingsUseCase {

    RegionalProfile profile(Actor actor);

    /** @param locale "en", "ar", or null to follow the organisation's default */
    RegionalProfile updatePreferences(Actor actor, String locale, DisplayCalendar calendar, RequestContext context);

    /** Administrators only (USER_MANAGE). */
    RegionalProfile updateOrganization(Actor actor, String baseCurrency, String timeZone, String defaultLocale,
                                       RequestContext context);

    /** Regional defaults of an organisation, for other modules (statements, reports). */
    OrganizationRegion organizationRegion(long organizationId);

    /**
     * What the console needs to render text, dates and money for this user.
     *
     * @param locale          the user's own choice, or null
     * @param effectiveLocale locale to render: the user's choice, else the organisation default
     */
    record RegionalProfile(String locale, String effectiveLocale, DisplayCalendar calendar,
                           String organizationDefaultLocale, String timeZone, String baseCurrency) {
    }

    record OrganizationRegion(String baseCurrency, String timeZone, String defaultLocale) {
    }
}
