package com.payops.identity.domain;

/**
 * Password sign-in (or password recovery) is not available for the account: it signs in only
 * through the organisation's identity provider. Answered with HTTP 403 {@code SSO_REQUIRED}.
 */
public class SsoRequiredException extends AuthenticationFailedException {

    public SsoRequiredException() {
        super("SSO_REQUIRED", "Your organisation requires single sign-on. Use \"Sign in with SSO\".");
    }
}
