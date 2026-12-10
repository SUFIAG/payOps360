package com.payops.identity.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.identity.application.port.input.ScimTokenAuthenticationUseCase;
import com.payops.identity.application.port.input.SsoAdministrationUseCase;
import com.payops.identity.application.port.output.OidcProvider;
import com.payops.identity.application.port.output.SamlProtocol;
import com.payops.identity.application.port.output.ScimTokenRepository;
import com.payops.identity.application.port.output.SecretCipher;
import com.payops.identity.application.port.output.SsoConfigurationRepository;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.ScimToken;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.SsoProtocol;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Single sign-on set-up and SCIM token lifecycle of one organisation.
 *
 * <p>The organisation uses OIDC or SAML ({@link SsoProtocol}); the other protocol's stored fields are
 * kept for a switch back. A change that involves SAML is audited as SAML_CONFIG_CHANGED, an
 * OIDC-only change as SSO_CONFIG_CHANGED. SAML signing certificates are public and returned in full.
 *
 * <p>The OIDC client secret is encrypted with the identity {@link SecretCipher} and is
 * write-only: responses only say whether one is stored. A SCIM token is shown once, stored as a
 * SHA-256 hash, and issuing a new one revokes the previous one.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class SsoAdministrationService implements SsoAdministrationUseCase, ScimTokenAuthenticationUseCase {

    private static final int MAX_TOKEN_LENGTH = 128;
    /** last_used_at is informational; writing it at most once a minute spares the database. */
    private static final java.time.Duration TOUCH_INTERVAL = java.time.Duration.ofMinutes(1);

    private final SsoConfigurationRepository configurations;
    private final ScimTokenRepository scimTokens;
    private final SecretCipher cipher;
    private final OidcProvider oidc;
    private final SamlProtocol saml;
    private final AuditTrail auditTrail;
    private final SsoSettings settings;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public SsoSettingsView settings(Actor actor) {
        return view(actor.organizationId(), configurations.find(actor.organizationId()).orElse(null));
    }

    @Override
    public SsoSettingsView update(Actor actor, UpdateCommand command, RequestContext context) {
        Optional<SsoConfiguration> existing = configurations.find(actor.organizationId());
        SsoProtocol protocol = command.protocol() == null ? SsoProtocol.OIDC : command.protocol();
        boolean secretChanged = command.clientSecret() != null && !command.clientSecret().isBlank();

        // OIDC fields: required for OIDC; for SAML, kept from the stored set-up for a switch back.
        String issuer = existing.map(SsoConfiguration::issuer).orElse(null);
        String clientId = existing.map(SsoConfiguration::clientId).orElse(null);
        String secretEncrypted = existing.map(SsoConfiguration::clientSecretEncrypted).orElse(null);
        // SAML fields: required for SAML; for OIDC, kept likewise.
        String entityId = existing.map(SsoConfiguration::samlIdpEntityId).orElse(null);
        String ssoUrl = existing.map(SsoConfiguration::samlSsoUrl).orElse(null);
        List<String> certificates = existing.map(SsoConfiguration::samlCertificates).orElse(List.of());

        if (protocol == SsoProtocol.OIDC) {
            issuer = SsoConfiguration.requireSecureUrl(command.issuer(), settings.allowInsecureLocalhost(),
                    "SSO_ISSUER_INVALID");
            if (command.clientId() == null || command.clientId().isBlank() || command.clientId().length() > 255) {
                throw new DomainException("SSO_CLIENT_ID_INVALID", "A client id of at most 255 characters is required");
            }
            clientId = command.clientId().trim();
            if (secretChanged) {
                secretEncrypted = cipher.encrypt(command.clientSecret().trim());
            } else if (secretEncrypted == null) {
                throw new DomainException("SSO_CLIENT_SECRET_REQUIRED", "The client secret is required");
            }
        } else {
            if (secretChanged) {
                throw new DomainException("SSO_CLIENT_SECRET_UNEXPECTED", "A client secret belongs to OIDC, not SAML");
            }
            entityId = SsoConfiguration.requireEntityId(command.samlIdpEntityId());
            ssoUrl = SsoConfiguration.requireSecureUrl(command.samlSsoUrl(), settings.allowInsecureLocalhost(),
                    "SAML_SSO_URL_INVALID");
            if (ssoUrl.length() > 1000) {
                throw new DomainException("SAML_SSO_URL_INVALID", "The sign-on URL is too long");
            }
            List<String> pems = command.samlCertificates() == null ? List.of()
                    : command.samlCertificates().stream().filter(p -> p != null && !p.isBlank()).toList();
            if (pems.isEmpty() || pems.size() > SsoConfiguration.MAX_SAML_CERTIFICATES) {
                throw new DomainException("SAML_CERTIFICATES_REQUIRED",
                        "Enter one signing certificate, or two during a certificate rollover");
            }
            certificates = pems.stream().map(p -> saml.parseCertificate(p).pem()).distinct().toList();
        }
        Role defaultRole = command.defaultRole() == null ? Role.ANALYST : command.defaultRole();
        if (defaultRole == Role.ADMIN) {
            throw new DomainException("SSO_DEFAULT_ROLE_INVALID",
                    "New single sign-on users cannot receive the ADMIN role automatically");
        }
        if (command.enforced() && !command.active()) {
            throw new DomainException("SSO_ENFORCE_REQUIRES_ACTIVE", "Single sign-on must be active to be enforced");
        }
        Instant now = clock.instant();
        SsoConfiguration saved = configurations.save(new SsoConfiguration(actor.organizationId(), issuer, clientId,
                secretEncrypted, SsoConfiguration.normalizeDomains(command.emailDomains()), command.enforced(),
                command.jitProvisioning(), defaultRole, command.active(), now,
                actor.isSystem() ? null : actor.userId(), protocol, entityId, ssoUrl, certificates));

        Map<String, String> details = new LinkedHashMap<>();
        details.put("protocol", saved.protocol().name());
        if (saved.usesSaml()) {
            details.put("idpEntityId", saved.samlIdpEntityId());
            details.put("ssoUrl", saved.samlSsoUrl());
            details.put("certificates", String.join(",", saved.samlCertificates().stream()
                    .map(p -> saml.parseCertificate(p).sha256Fingerprint()).toList()));
        } else {
            details.put("issuer", saved.issuer());
            details.put("secretChanged", String.valueOf(secretChanged));
        }
        details.put("domains", String.join(",", saved.emailDomains()));
        details.put("enforced", String.valueOf(saved.enforced()));
        details.put("jitProvisioning", String.valueOf(saved.jitProvisioning()));
        details.put("defaultRole", saved.defaultRole().name());
        details.put("active", String.valueOf(saved.active()));
        details.put("created", String.valueOf(existing.isEmpty()));
        boolean samlTouched = saved.usesSaml() || existing.map(SsoConfiguration::usesSaml).orElse(false);
        audit(actor, samlTouched ? AuditAction.SAML_CONFIG_CHANGED : AuditAction.SSO_CONFIG_CHANGED,
                "SSO_CONFIGURATION", context, details);
        return view(actor.organizationId(), saved);
    }

    @Override
    @Transactional(readOnly = true)
    public SamlMetadataImport importSamlMetadata(Actor actor, String xml) {
        SamlProtocol.IdpMetadata metadata = saml.parseIdpMetadata(xml);
        return new SamlMetadataImport(metadata.entityId(), metadata.ssoUrl(),
                metadata.certificates().stream().map(this::certificateView).toList());
    }

    @Override
    @Transactional(readOnly = true)
    public ConnectionTest test(Actor actor, String issuer) {
        String target = issuer != null && !issuer.isBlank() ? issuer
                : configurations.find(actor.organizationId()).map(SsoConfiguration::issuer).filter(i -> i != null).orElseThrow(() ->
                new DomainException("SSO_NOT_CONFIGURED", "Enter an issuer URL or save the configuration first"));
        try {
            String checked = SsoConfiguration.requireSecureUrl(target, settings.allowInsecureLocalhost(),
                    "SSO_ISSUER_INVALID");
            OidcProvider.Discovery d = oidc.discover(checked);
            return new ConnectionTest(true, d.issuer(), d.authorizationEndpoint(), d.tokenEndpoint(), d.jwksUri(), null);
        } catch (DomainException e) {
            return new ConnectionTest(false, target, null, null, null, e.getMessage());
        }
    }

    @Override
    public IssuedScimToken issueScimToken(Actor actor, RequestContext context) {
        Instant now = clock.instant();
        int revoked = scimTokens.revokeActive(actor.organizationId(), now);
        String raw = ScimToken.generate();
        ScimToken token = scimTokens.create(actor.organizationId(), ScimToken.hash(raw),
                actor.isSystem() ? null : actor.userId(), now);
        audit(actor, AuditAction.SCIM_TOKEN_ISSUED, "SCIM_TOKEN", context,
                Map.of("tokenId", String.valueOf(token.id()), "revokedPrevious", String.valueOf(revoked)));
        return new IssuedScimToken(raw, token.createdAt());
    }

    @Override
    public void revokeScimToken(Actor actor, RequestContext context) {
        int revoked = scimTokens.revokeActive(actor.organizationId(), clock.instant());
        if (revoked > 0) {
            audit(actor, AuditAction.SCIM_TOKEN_ISSUED, "SCIM_TOKEN", context, Map.of("revoked", "true"));
        }
    }

    @Override
    public Optional<ScimClient> authenticate(String rawToken) {
        if (rawToken == null || !rawToken.startsWith(ScimToken.PREFIX) || rawToken.length() > MAX_TOKEN_LENGTH) {
            return Optional.empty();
        }
        Optional<ScimToken> token = scimTokens.findActiveByHash(ScimToken.hash(rawToken));
        Instant now = clock.instant();
        token.filter(t -> t.lastUsedAt() == null || t.lastUsedAt().isBefore(now.minus(TOUCH_INTERVAL)))
                .ifPresent(t -> scimTokens.touch(t.id(), now));
        return token.map(t -> new ScimClient(t.id(), t.organizationId()));
    }

    private SsoSettingsView view(long organizationId, SsoConfiguration c) {
        ScimStatus scim = scimTokens.findActive(organizationId)
                .map(t -> new ScimStatus(true, t.createdAt(), t.lastUsedAt()))
                .orElse(new ScimStatus(false, null, null));
        if (c == null) {
            return new SsoSettingsView(false, null, null, false, List.of(), false, true, Role.ANALYST,
                    false, null, settings.redirectUri(), scim, SsoProtocol.OIDC, samlView(null));
        }
        return new SsoSettingsView(true, c.issuer(), c.clientId(), c.clientSecretEncrypted() != null,
                c.emailDomains(), c.enforced(), c.jitProvisioning(), c.defaultRole(), c.active(), c.updatedAt(),
                settings.redirectUri(), scim, c.protocol(), samlView(c));
    }

    private SamlView samlView(SsoConfiguration c) {
        List<CertificateView> certificates = c == null ? List.of()
                : c.samlCertificates().stream().map(this::certificateView).toList();
        return new SamlView(c == null ? null : c.samlIdpEntityId(), c == null ? null : c.samlSsoUrl(), certificates,
                settings.samlEntityId(), settings.samlAcsUrl(), settings.samlMetadataUrl());
    }

    private CertificateView certificateView(String pem) {
        SamlProtocol.CertificateInfo info = saml.parseCertificate(pem);
        return new CertificateView(info.pem(), info.subject(), info.notAfter(), info.sha256Fingerprint());
    }

    private void audit(Actor actor, AuditAction action, String resourceType, RequestContext context,
                       Map<String, String> details) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.isSystem() ? null : actor.userId(),
                actor.email(), action, resourceType, String.valueOf(actor.organizationId()), AuditOutcome.SUCCESS,
                context.ipAddress(), context.userAgent(), details, clock.instant()));
    }
}
