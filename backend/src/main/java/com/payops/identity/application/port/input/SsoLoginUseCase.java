package com.payops.identity.application.port.input;

import com.payops.shared.application.RequestContext;

/**
 * Single sign-on start (OIDC or SAML, by the organisation's protocol) and the OpenID Connect
 * callback (authorisation code flow with PKCE and nonce). SAML responses: {@link SamlLoginUseCase}.
 */
public interface SsoLoginUseCase {

    /**
     * Finds the identity provider for the e-mail domain and prepares the redirect. The answer has
     * the same shape whether or not the domain uses single sign-on: an unknown domain is sent to
     * the console's neutral {@code /sso/continue} page.
     *
     * @return the redirect URL plus a browser binding secret the web adapter keeps in an
     *         HttpOnly cookie; the callback must present it again
     */
    SsoStart start(String email, RequestContext context);

    /** Completes the sign-in and issues a session exactly like password sign-in does. */
    AuthOutcome.Authenticated complete(String code, String state, String browserBinding, RequestContext context);

    record SsoStart(String authorizationUrl, String browserBinding) {
    }
}
