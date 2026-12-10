package com.payops.identity.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.identity.application.port.input.RegionalSettingsUseCase;
import com.payops.identity.application.port.output.OrganizationRepository;
import com.payops.identity.application.port.output.UserRepository;
import com.payops.identity.domain.DisplayCalendar;
import com.payops.identity.domain.Organization;
import com.payops.identity.domain.UserPreferences;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Transactional
public class RegionalSettingsService implements RegionalSettingsUseCase {

    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public RegionalProfile profile(Actor actor) {
        return profile(organization(actor.organizationId()), users.preferences(actor.userId()));
    }

    @Override
    public RegionalProfile updatePreferences(Actor actor, String locale, DisplayCalendar calendar,
                                             RequestContext context) {
        UserPreferences before = users.preferences(actor.userId());
        UserPreferences after = new UserPreferences(blankToNull(locale), calendar);
        if (!after.equals(before)) {
            users.savePreferences(actor.userId(), after);
            audit(actor, AuditAction.PREFERENCES_UPDATED, "USER", String.valueOf(actor.userId()), context,
                    changes("locale", before.locale(), after.locale(), "calendar", before.calendar(), after.calendar()));
        }
        return profile(organization(actor.organizationId()), after);
    }

    @Override
    public RegionalProfile updateOrganization(Actor actor, String baseCurrency, String timeZone, String defaultLocale,
                                              RequestContext context) {
        Organization before = organization(actor.organizationId());
        Organization after = before.withRegionalSettings(currency(baseCurrency), zone(timeZone), locale(defaultLocale));
        if (!after.equals(before)) {
            organizations.save(after);
            audit(actor, AuditAction.ORGANIZATION_SETTINGS_UPDATED, "ORGANIZATION", before.publicId().toString(),
                    context, changes("baseCurrency", before.baseCurrency(), after.baseCurrency(),
                            "timeZone", before.timeZone(), after.timeZone(),
                            "defaultLocale", before.defaultLocale(), after.defaultLocale()));
        }
        return profile(after, users.preferences(actor.userId()));
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationRegion organizationRegion(long organizationId) {
        Organization org = organization(organizationId);
        return new OrganizationRegion(org.baseCurrency(), org.timeZone(), org.defaultLocale());
    }

    private static RegionalProfile profile(Organization org, UserPreferences prefs) {
        String effective = prefs.locale() != null ? prefs.locale() : org.defaultLocale();
        return new RegionalProfile(prefs.locale(), effective, prefs.calendar(), org.defaultLocale(), org.timeZone(),
                org.baseCurrency());
    }

    private Organization organization(long id) {
        return organizations.findById(id).orElseThrow(() -> new NotFoundException("Organization", String.valueOf(id)));
    }

    static String currency(String value) {
        String code = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        try {
            if (code.matches("[A-Z]{3}")) {
                return Currency.getInstance(code).getCurrencyCode();
            }
        } catch (IllegalArgumentException ignored) {
            // fall through to the domain error
        }
        throw new DomainException("INVALID_CURRENCY", "Base currency must be a valid ISO 4217 code");
    }

    static String zone(String value) {
        // Region ids only (for example Asia/Riyadh): fixed offsets ignore daylight saving and
        // abbreviations such as "AST" are ambiguous.
        if (value != null && value.contains("/")) {
            try {
                return ZoneId.of(value.trim()).getId();
            } catch (DateTimeException ignored) {
                // fall through to the domain error
            }
        }
        throw new DomainException("INVALID_TIME_ZONE", "Time zone must be an IANA region such as Asia/Riyadh");
    }

    private static String locale(String value) {
        String code = blankToNull(value);
        if (code == null || !UserPreferences.SUPPORTED_LOCALES.contains(code)) {
            throw new DomainException("UNSUPPORTED_LOCALE", "Language must be one of " + UserPreferences.SUPPORTED_LOCALES);
        }
        return code;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static Map<String, String> changes(Object... keyBeforeAfter) {
        Map<String, String> details = new LinkedHashMap<>();
        for (int i = 0; i < keyBeforeAfter.length; i += 3) {
            if (!Objects.equals(keyBeforeAfter[i + 1], keyBeforeAfter[i + 2])) {
                details.put((String) keyBeforeAfter[i],
                        keyBeforeAfter[i + 1] + " -> " + keyBeforeAfter[i + 2]);
            }
        }
        return details;
    }

    private void audit(Actor actor, AuditAction action, String resourceType, String resourceId, RequestContext context,
                       Map<String, String> details) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(), action, resourceType,
                resourceId, AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(), details, clock.instant()));
    }
}
