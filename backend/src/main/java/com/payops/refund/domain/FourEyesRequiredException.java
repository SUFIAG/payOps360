package com.payops.refund.domain;

import com.payops.shared.domain.DomainException;

/** The approver of a refund must be someone other than its requester. Mapped to HTTP 403. */
public class FourEyesRequiredException extends DomainException {

    public FourEyesRequiredException() {
        super("FOUR_EYES_REQUIRED", "A refund must be approved by someone other than the person who requested it");
    }
}
