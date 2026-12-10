package com.payops.connector.application.port.output;

import com.payops.payment.domain.PaymentStatus;

import java.math.BigDecimal;
import java.util.Optional;

/** The payment module, as seen by the connector. Calls run as the tenant's system actor. */
public interface PaymentLedger {

    /** Creates (or idempotently replays) a payment reported by a provider and returns its reference. */
    String create(long organizationId, NewPayment payment);

    Optional<PaymentStatus> status(long organizationId, String reference);

    void transition(long organizationId, String reference, PaymentStatus status, String reason, String failureCode,
                    String failureMessage);

    record NewPayment(String idempotencyKey, String merchantReference, BigDecimal amount, String currency,
                      String providerCode, String customerRef, String cardLast4, String country,
                      PaymentStatus outcome, String failureCode, String failureMessage) {
    }
}
