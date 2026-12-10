package com.payops.payout.domain;

import com.payops.shared.domain.DomainException;

/** A payout batch needs approval by someone other than its creator (and its first approver). HTTP 403. */
public class FourEyesRequiredException extends DomainException {

    public FourEyesRequiredException(String message) {
        super("FOUR_EYES_REQUIRED", message);
    }
}
