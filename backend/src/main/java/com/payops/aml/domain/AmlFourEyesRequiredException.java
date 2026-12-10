package com.payops.aml.domain;

import com.payops.shared.domain.DomainException;

/** An escalated case must be closed or reported by someone other than the person who escalated it. HTTP 403. */
public class AmlFourEyesRequiredException extends DomainException {

    public AmlFourEyesRequiredException() {
        super("FOUR_EYES_REQUIRED",
                "An escalated case must be closed or reported by someone other than the person who escalated it");
    }
}
