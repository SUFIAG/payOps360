package com.payops.identity.application.port.output;

/**
 * An OpenID Connect identity provider reached over HTTPS: discovery, authorisation-code
 * exchange and ID token verification. Failures during sign-in throw
 * {@link com.payops.identity.domain.SsoLoginException} with a reason code; an unreachable
 * provider throws {@link com.payops.identity.domain.IdentityProviderUnavailableException}.
 */
public interface OidcProvider {

    /** The provider's discovery document (cached); its {@code issuer} must equal the configured one. */
    Discovery discover(String issuer);

    /** Exchanges the authorisation code (client_secret_post with PKCE) and returns the raw ID token. */
    String exchangeCode(Discovery discovery, String clientId, String clientSecret, String code, String codeVerifier,
                        String redirectUri);

    /**
     * Verifies the ID token: RS256/ES256 signature against the provider's JWKS, issuer, audience,
     * expiry and issue time (60 seconds of clock skew) and nonce.
     */
    IdTokenClaims verifyIdToken(Discovery discovery, String idToken, String clientId, String expectedNonce);

    record Discovery(String issuer, String authorizationEndpoint, String tokenEndpoint, String jwksUri) {
    }

    /** @param emailVerified null when the provider does not send the claim */
    record IdTokenClaims(String subject, String email, Boolean emailVerified, String name, String givenName,
                         String familyName) {
    }
}
