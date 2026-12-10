package com.payops.identity.domain;

import java.time.Duration;
import java.time.Instant;

/**
 * A single sign-on attempt between the redirect to the identity provider and the callback.
 * Only hashes of the {@code state} value (the SAML RelayState) and of the browser binding secret
 * are kept; the PKCE verifier is encrypted at rest.
 *
 * @param nonce                 OIDC only
 * @param codeVerifierEncrypted OIDC only
 * @param samlRequestId         SAML only: the AuthnRequest ID the response must answer (InResponseTo)
 */
public record SsoLoginState(Long id, long organizationId, String stateHash, String browserHash, String nonce,
                            String codeVerifierEncrypted, Instant expiresAt, Instant createdAt,
                            SsoProtocol protocol, String samlRequestId) {

    public static final Duration TTL = Duration.ofMinutes(10);
    /** Lifetime of the one-time code that carries a verified SAML assertion from the ACS to the console. */
    public static final Duration HANDOFF_TTL = Duration.ofMinutes(2);

    public SsoLoginState {
        protocol = protocol == null ? SsoProtocol.OIDC : protocol;
    }

    /** An OpenID Connect attempt. */
    public SsoLoginState(Long id, long organizationId, String stateHash, String browserHash, String nonce,
                         String codeVerifierEncrypted, Instant expiresAt, Instant createdAt) {
        this(id, organizationId, stateHash, browserHash, nonce, codeVerifierEncrypted, expiresAt, createdAt,
                SsoProtocol.OIDC, null);
    }

    /** A SAML attempt. */
    public static SsoLoginState saml(long organizationId, String stateHash, String browserHash, String requestId,
                                     Instant now) {
        return new SsoLoginState(null, organizationId, stateHash, browserHash, null, null, now.plus(TTL), now,
                SsoProtocol.SAML, requestId);
    }

    /**
     * A SAML attempt whose assertion the ACS verified, redeemed with its hand-off code.
     *
     * @param email the verified e-mail address from the assertion
     * @param name  display name from the assertion attributes, may be null
     */
    public record SamlHandoff(long stateId, long organizationId, String browserHash, String email, String name) {
    }
}
