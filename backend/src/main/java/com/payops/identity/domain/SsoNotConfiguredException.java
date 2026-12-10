package com.payops.identity.domain;

import com.payops.shared.domain.DomainException;

/** No active single sign-on set-up covers the e-mail domain. Answered with HTTP 404. */
public class SsoNotConfiguredException extends DomainException {

    public SsoNotConfiguredException() {
        super("SSO_NOT_CONFIGURED", "Single sign-on is not set up for this e-mail domain");
    }
}
