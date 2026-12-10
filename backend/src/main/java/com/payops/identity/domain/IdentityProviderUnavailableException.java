package com.payops.identity.domain;

import com.payops.shared.domain.DomainException;

/** The identity provider could not be reached or answered unusably. Answered with HTTP 502. */
public class IdentityProviderUnavailableException extends DomainException {

    public IdentityProviderUnavailableException(String detail) {
        super("SSO_PROVIDER_UNAVAILABLE", "The identity provider could not be reached: " + detail);
    }
}
