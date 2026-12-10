package com.payops.payout.domain;

import com.payops.shared.domain.DomainException;

import java.util.List;

/** Payout rows failed validation; nothing was created. HTTP 422 with the row errors. */
public class PayoutValidationException extends DomainException {

    private final transient List<RowError> errors;

    public PayoutValidationException(List<RowError> errors) {
        super("PAYOUT_VALIDATION_FAILED", errors.size() + " payout row problem(s); nothing was created");
        this.errors = List.copyOf(errors);
    }

    public List<RowError> errors() {
        return errors;
    }
}
