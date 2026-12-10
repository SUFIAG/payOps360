package com.payops.payout.domain;

import java.math.BigDecimal;

/** A payout row that passed validation: normalised beneficiary details plus amount. */
public record ValidatedLine(int row, Long beneficiaryId, PayoutDetails details, BigDecimal amount, String bankName) {
}
