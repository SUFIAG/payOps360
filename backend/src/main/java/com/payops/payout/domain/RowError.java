package com.payops.payout.domain;

/**
 * A validation problem of one payout row. {@code row} 0 means the file as a whole.
 * {@code code} is stable and translatable; {@code message} is English.
 */
public record RowError(int row, String field, String code, String message) {
}
