package com.payops.identity.application.port.input;

import com.payops.shared.application.RequestContext;

/**
 * SAML 2.0 sign-in, service provider side. The identity provider posts the Response to the
 * Assertion Consumer Service; after verification the browser is redirected to the console with a
 * one-time hand-off code, which the console redeems together with the browser binding cookie set
 * at start (the IdP's cross-site POST cannot carry that SameSite=Strict cookie).
 */
public interface SamlLoginUseCase {

    /** The service provider metadata XML. */
    String serviceProviderMetadata();

    /**
     * Verifies a Response posted to the ACS.
     *
     * @return the console URL to redirect the browser to: the callback page with a hand-off code,
     *         or with a generic error; the failure reason only goes to the audit trail
     */
    String consume(String samlResponse, String relayState, RequestContext context);

    /** Redeems the hand-off code and issues a session exactly like password sign-in. */
    AuthOutcome.Authenticated complete(String handoffCode, String browserBinding, RequestContext context);
}
