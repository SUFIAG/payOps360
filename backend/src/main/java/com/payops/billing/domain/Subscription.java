package com.payops.billing.domain;

import java.time.Instant;

/** One period of an organisation on a plan; {@code effectiveTo} is null for the current one. */
public record Subscription(long organizationId, String planCode, Instant effectiveFrom, Instant effectiveTo,
                           String changedBy) {
}
