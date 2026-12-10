package com.payops.identity.domain;

/**
 * A single sign-on attempt failed. The client always sees the same generic message; the
 * {@link #reason()} code is only written to the audit trail.
 */
public class SsoLoginException extends AuthenticationFailedException {

    private final String reason;

    public SsoLoginException(String reason) {
        super("SSO_LOGIN_FAILED", "Single sign-on failed. Please try again or contact your administrator.");
        this.reason = reason;
    }

    public String reason() {
        return reason;
    }
}
