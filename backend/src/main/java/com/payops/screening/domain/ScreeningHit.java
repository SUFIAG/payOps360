package com.payops.screening.domain;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A potential sanctions match of a payment counterparty, waiting for or carrying a compliance
 * decision. The screened name is kept only here (not on the payment) to minimise personal data.
 */
public record ScreeningHit(Long id, long organizationId, String paymentReference, String screenedName,
                           String screenedCountry, ListSource listSource, String listRef, String matchedName,
                           BigDecimal score, HitStatus status, String reviewedBy, String reviewNote,
                           Instant reviewedAt, Instant createdAt) {
}
