package com.payops.identity.domain;

import com.payops.shared.domain.DomainException;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * An organisation's single sign-on set-up: OpenID Connect or SAML 2.0 ({@link #protocol()}).
 * The OIDC fields are null while SAML is used and vice versa may be kept for a switch back.
 *
 * @param clientSecretEncrypted the client secret, encrypted at rest; never leaves the server
 * @param emailDomains          lower-case e-mail domains routed to this identity provider; a domain
 *                              belongs to at most one organisation
 * @param enforced              password sign-in is refused for the organisation's non-admin users
 * @param jitProvisioning       unknown users with a matching domain get an account at first sign-in
 * @param defaultRole           role of just-in-time users and of users removed from their SCIM group
 * @param samlIdpEntityId       SAML: the IdP's entityID, the expected Issuer of responses and assertions
 * @param samlSsoUrl            SAML: the IdP's SingleSignOnService URL (HTTP-Redirect binding)
 * @param samlCertificates      SAML: one or two PEM certificates the IdP signs with (two during a rollover)
 */
public record SsoConfiguration(long organizationId, String issuer, String clientId, String clientSecretEncrypted,
                               List<String> emailDomains, boolean enforced, boolean jitProvisioning,
                               Role defaultRole, boolean active, Instant updatedAt, Long updatedBy,
                               SsoProtocol protocol, String samlIdpEntityId, String samlSsoUrl,
                               List<String> samlCertificates) {

    private static final Pattern DOMAIN = Pattern.compile(
            "^(?=.{4,253}$)([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
    /** Consumer mailbox providers: nobody may route them to a company identity provider. */
    private static final Set<String> PUBLIC_MAIL_DOMAINS = Set.of(
            "gmail.com", "googlemail.com", "outlook.com", "hotmail.com", "live.com", "msn.com", "yahoo.com",
            "icloud.com", "me.com", "aol.com", "proton.me", "protonmail.com", "gmx.com", "yandex.com", "mail.com");
    public static final int MAX_DOMAINS = 20;
    public static final int MAX_SAML_CERTIFICATES = 2;

    public SsoConfiguration {
        emailDomains = List.copyOf(emailDomains);
        protocol = protocol == null ? SsoProtocol.OIDC : protocol;
        samlCertificates = samlCertificates == null ? List.of() : List.copyOf(samlCertificates);
        if (protocol == SsoProtocol.SAML && (samlIdpEntityId == null || samlSsoUrl == null
                || samlCertificates.isEmpty() || samlCertificates.size() > MAX_SAML_CERTIFICATES)) {
            throw new DomainException("SAML_CONFIG_INCOMPLETE",
                    "SAML needs the IdP entity ID, the sign-on URL and one or two signing certificates");
        }
    }

    /** An OpenID Connect set-up. */
    public SsoConfiguration(long organizationId, String issuer, String clientId, String clientSecretEncrypted,
                            List<String> emailDomains, boolean enforced, boolean jitProvisioning, Role defaultRole,
                            boolean active, Instant updatedAt, Long updatedBy) {
        this(organizationId, issuer, clientId, clientSecretEncrypted, emailDomains, enforced, jitProvisioning,
                defaultRole, active, updatedAt, updatedBy, SsoProtocol.OIDC, null, null, List.of());
    }

    public boolean usesSaml() {
        return protocol == SsoProtocol.SAML;
    }

    /** The issuer recorded in audit entries: the OIDC issuer or the SAML IdP entity ID. */
    public String identityProvider() {
        return usesSaml() ? samlIdpEntityId : issuer;
    }

    /**
     * A SAML entity ID: an absolute URI or URN of at most 500 characters, without whitespace.
     */
    public static String requireEntityId(String entityId) {
        String value = entityId == null ? "" : entityId.trim();
        if (value.isEmpty() || value.length() > 500 || !value.matches("^[A-Za-z][A-Za-z0-9+.-]*:\\S+$")) {
            throw new DomainException("SAML_ENTITY_ID_INVALID", "The IdP entity ID must be an absolute URI or URN");
        }
        return value;
    }

    /** True when an e-mail address belongs to one of this configuration's domains. */
    public boolean coversEmail(String email) {
        return emailDomains.contains(domainOf(email));
    }

    public boolean refusesPasswordSignIn(Role role) {
        return active && enforced && role != Role.ADMIN;
    }

    /** The domain part of an e-mail address, lower-cased; empty when there is none. */
    public static String domainOf(String email) {
        if (email == null) {
            return "";
        }
        int at = email.lastIndexOf('@');
        return at < 0 ? "" : email.substring(at + 1).trim().toLowerCase(Locale.ROOT);
    }

    /** Trims, lower-cases, de-duplicates and validates a list of e-mail domains. */
    public static List<String> normalizeDomains(List<String> domains) {
        if (domains == null || domains.isEmpty()) {
            throw new DomainException("SSO_DOMAINS_REQUIRED", "At least one e-mail domain is required");
        }
        Set<String> result = new LinkedHashSet<>();
        for (String raw : domains) {
            String domain = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (domain.startsWith("@")) {
                domain = domain.substring(1);
            }
            if (!DOMAIN.matcher(domain).matches()) {
                throw new DomainException("SSO_DOMAIN_INVALID", "'" + raw + "' is not a valid e-mail domain");
            }
            if (PUBLIC_MAIL_DOMAINS.contains(domain)) {
                throw new DomainException("SSO_DOMAIN_NOT_ALLOWED",
                        "'" + domain + "' is a public mail domain and cannot be used for single sign-on");
            }
            result.add(domain);
        }
        if (result.size() > MAX_DOMAINS) {
            throw new DomainException("SSO_DOMAINS_TOO_MANY", "At most " + MAX_DOMAINS + " domains are allowed");
        }
        return List.copyOf(result);
    }

    /**
     * Issuer and identity provider endpoints must use https. Plain http is accepted only for a
     * loopback host and only when {@code allowLocalHttp} is set (development and tests).
     */
    public static String requireSecureUrl(String url, boolean allowLocalHttp, String code) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.trim());
        } catch (IllegalArgumentException e) {
            throw new DomainException(code, "'" + url + "' is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty() || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new DomainException(code, "'" + url + "' is not a valid URL");
        }
        boolean loopback = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
        if (!scheme.equals("https") && !(scheme.equals("http") && allowLocalHttp && loopback)) {
            throw new DomainException(code, "The URL must use https");
        }
        return uri.toString();
    }
}
