package com.payops.ledger.domain;

public enum EntryKind {
    PAYMENT_CAPTURE,
    PAYMENT_SETTLE,
    REFUND,
    CHARGEBACK,
    PAYOUT,
    MANUAL,
    REVERSAL
}
