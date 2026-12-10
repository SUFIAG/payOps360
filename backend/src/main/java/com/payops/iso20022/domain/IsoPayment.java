package com.payops.iso20022.domain;

import com.payops.payment.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The payment facts an ISO 20022 message needs.
 *
 * @param statusChangedAt when the current status was reached (booking time of statement entries)
 */
public record IsoPayment(String reference, String merchantReference, BigDecimal amount, String currency,
                         PaymentStatus status, String failureCode, Instant createdAt, Instant statusChangedAt) {
}
