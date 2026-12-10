package com.payops.identity.application.port.input;

import com.payops.identity.domain.Role;
import com.payops.identity.domain.SsoProtocol;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;

/**
 * Single sign-on and SCIM set-up of the caller's organisation (permission SSO_MANAGE).
 */
public interface SsoAdministrationUseCase {

    SsoSettingsView settings(Actor actor);

    /** @param clientSecret null or blank keeps the stored secret; required for the first save */
    SsoSettingsView update(Actor actor, UpdateCommand command, RequestContext context);

    /** Fetches the discovery document of {@code issuer}, or of the stored issuer when null. */
    ConnectionTest test(Actor actor, String issuer);

    /** Issues a new SCIM token, revoking the previous one. The plaintext is returned only here. */
    IssuedScimToken issueScimToken(Actor actor, RequestContext context);

    void revokeScimToken(Actor actor, RequestContext context);

    /** Reads IdP metadata XML into the SAML fields for the form; nothing is saved. */
    SamlMetadataImport importSamlMetadata(Actor actor, String xml);

    /**
     * @param protocol null means OIDC. The OIDC fields are required for OIDC, the SAML fields for SAML;
     *                 the other protocol's stored fields are kept
     */
    record UpdateCommand(SsoProtocol protocol, String issuer, String clientId, String clientSecret,
                         List<String> emailDomains, boolean enforced, boolean jitProvisioning, Role defaultRole,
                         boolean active, String samlIdpEntityId, String samlSsoUrl, List<String> samlCertificates) {

        /** An OIDC update. */
        public UpdateCommand(String issuer, String clientId, String clientSecret, List<String> emailDomains,
                             boolean enforced, boolean jitProvisioning, Role defaultRole, boolean active) {
            this(SsoProtocol.OIDC, issuer, clientId, clientSecret, emailDomains, enforced, jitProvisioning,
                    defaultRole, active, null, null, null);
        }
    }

    /**
     * @param configured  false until the first save; the other SSO fields are then null
     * @param redirectUri the OIDC callback URL to register at the identity provider
     * @param saml        the SAML fields and the service provider values to give the identity provider
     */
    record SsoSettingsView(boolean configured, String issuer, String clientId, boolean hasClientSecret,
                           List<String> emailDomains, boolean enforced, boolean jitProvisioning, Role defaultRole,
                           boolean active, Instant updatedAt, String redirectUri, ScimStatus scim,
                           SsoProtocol protocol, SamlView saml) {
    }

    /**
     * @param spEntityId   the service provider entity ID (Audience)
     * @param acsUrl       Assertion Consumer Service URL, HTTP-POST binding (Recipient, Destination)
     * @param metadataUrl  SP metadata the identity provider can import
     */
    record SamlView(String idpEntityId, String ssoUrl, List<CertificateView> certificates, String spEntityId,
                    String acsUrl, String metadataUrl) {
    }

    record CertificateView(String pem, String subject, Instant notAfter, String sha256Fingerprint) {
    }

    record SamlMetadataImport(String idpEntityId, String ssoUrl, List<CertificateView> certificates) {
    }

    record ScimStatus(boolean tokenActive, Instant tokenCreatedAt, Instant tokenLastUsedAt) {
    }

    record ConnectionTest(boolean ok, String issuer, String authorizationEndpoint, String tokenEndpoint,
                          String jwksUri, String error) {
    }

    record IssuedScimToken(String token, Instant createdAt) {
    }
}
