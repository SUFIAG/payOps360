package com.payops.identity.domain;

import com.payops.shared.domain.DomainException;

/** The identity is proven but the account may not sign in (e.g. disabled). Answered with HTTP 403. */
public class AccountAccessDeniedException extends DomainException {

    public AccountAccessDeniedException(String code, String message) {
        super(code, message);
    }
}
