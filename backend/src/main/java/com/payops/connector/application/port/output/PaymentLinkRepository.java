package com.payops.connector.application.port.output;

import java.util.Optional;

/** Maps provider payment ids to PayOps360 payment references. */
public interface PaymentLinkRepository {

    Optional<String> paymentReference(long connectionId, String externalPaymentId);

    Optional<String> externalPaymentId(long organizationId, long connectionId, String paymentReference);

    void save(long organizationId, long connectionId, String externalPaymentId, String paymentReference);
}
