package com.payops.connector.domain;

/** Payment states a provider event can report, before PayOps360 maps them to its own lifecycle. */
public enum ProviderPaymentState {
    INITIATED,
    AUTHORIZED,
    /** Funds captured. Becomes SETTLED or CAPTURED depending on the connection's settle-on-capture flag. */
    CAPTURED,
    FAILED,
    CANCELLED
}
