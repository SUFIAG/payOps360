package com.payops.identity.application.port.output;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * SAML 2.0 Web Browser SSO, service provider side: AuthnRequest (HTTP-Redirect binding), SP
 * metadata, IdP metadata import and strict verification of a Response posted to the ACS
 * (HTTP-POST binding). Verification failures throw
 * {@link com.payops.identity.domain.SsoLoginException} with a reason code; invalid
 * administrator input throws {@link com.payops.shared.domain.DomainException}.
 */
public interface SamlProtocol {

    /** The IdP sign-on URL with a deflated, base64 encoded AuthnRequest and the RelayState. */
    String authnRequestUrl(String idpSsoUrl, String requestId, String spEntityId, String acsUrl, String relayState,
                           Instant now);

    /** The SP metadata document (EntityDescriptor with the ACS endpoint). */
    String serviceProviderMetadata(String spEntityId, String acsUrl);

    /** Reads entity ID, HTTP-Redirect sign-on URL and signing certificates from IdP metadata XML. */
    IdpMetadata parseIdpMetadata(String xml);

    /**
     * Parses a PEM (or bare base64 DER) X.509 certificate and returns it in canonical PEM form.
     * RSA keys must have at least 2048 bits; RSA and EC keys are accepted.
     */
    CertificateInfo parseCertificate(String pem);

    /** The InResponseTo of a base64 encoded Response, read before verification to find the attempt. */
    String inResponseTo(String samlResponse);

    /** Verifies the base64 encoded Response against the expectations and returns the asserted identity. */
    VerifiedAssertion verify(String samlResponse, Expectations expectations);

    record IdpMetadata(String entityId, String ssoUrl, List<String> certificates) {
    }

    record CertificateInfo(String pem, String subject, Instant notAfter, String sha256Fingerprint) {
    }

    /**
     * @param certificates PEM certificates any of which may have signed the Response or Assertion
     * @param clockSkew    tolerance applied to NotBefore and NotOnOrAfter
     */
    record Expectations(String idpEntityId, List<String> certificates, String spEntityId, String acsUrl,
                        String requestId, Instant now, Duration clockSkew) {
    }

    /**
     * @param expiresAt latest NotOnOrAfter of the assertion; the ID is remembered until then
     * @param email     e-mail from the usual attributes, else the NameID when it is an address; may be null
     * @param name      display name from the attributes; may be null
     */
    record VerifiedAssertion(String assertionId, Instant expiresAt, String nameId, String email, String name) {
    }
}
