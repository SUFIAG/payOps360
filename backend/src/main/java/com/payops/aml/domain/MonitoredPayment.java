package com.payops.aml.domain;

import com.payops.payment.domain.PaymentScreeningStatus;
import com.payops.payment.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The facts of a payment that AML monitoring looks at.
 *
 * @param amountSar amount converted to SAR at the platform FX rate (equal to amount for SAR)
 * @param screeningStatus null when the payment was not screened
 */
public record MonitoredPayment(long id, long organizationId, String reference, String customerRef, BigDecimal amount,
                               String currency, BigDecimal amountSar, String country, PaymentStatus status,
                               PaymentScreeningStatus screeningStatus, Instant createdAt, Instant statusChangedAt,
                               Instant updatedAt, String method) {
}
