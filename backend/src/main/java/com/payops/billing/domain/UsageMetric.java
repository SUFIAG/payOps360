package com.payops.billing.domain;

public enum UsageMetric {
    /** Payments ingested in the billing period. Soft limit: billed as overage. */
    PAYMENTS,
    /** Generative AI tokens (input plus output) in the billing period. Hard limit. */
    AI_TOKENS,
    /** Accounts that can sign in or are invited. Hard limit. */
    SEATS
}
