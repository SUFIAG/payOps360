package com.payops.refund.application.port.input;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Refund and dispute facts reported by a provider (webhooks). Every call is idempotent per
 * external id and runs as the tenant's system actor.
 */
public interface ProviderCaseUseCase {

    /**
     * A refund succeeded at the provider. With an external id it confirms the matching submitted
     * refund, or records a refund made outside PayOps360. Without one, {@code amount} is the
     * provider's running total of refunds on the payment.
     */
    void refundSucceeded(long organizationId, String paymentReference, String externalRefundId, BigDecimal amount,
                         String currency, boolean cumulative);

    void disputeOpened(long organizationId, String paymentReference, String externalDisputeId, String reasonCode,
                       BigDecimal amount, String currency, Instant dueBy);

    void disputeClosed(long organizationId, String paymentReference, String externalDisputeId, String reasonCode,
                       BigDecimal amount, String currency, boolean won);
}
