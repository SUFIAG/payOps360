package com.payops.connector.application.port.input;

import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.util.Optional;

/** Submits refunds to the provider a payment was made with, when a connection allows it. */
public interface ProviderRefundUseCase {

    /**
     * Sends the refund through the provider's API. Empty when the provider has no active
     * connection with an API key, or the payment did not come through the connector (PayOps360
     * then does not know the provider's payment id).
     *
     * @throws ProviderRefundException with a message that is safe to show and store
     */
    Optional<Submission> submitRefund(long organizationId, String providerCode, String paymentReference,
                                      BigDecimal amount, String currency, String idempotencyKey);

    record Submission(String externalRefundId, boolean succeeded) {
    }

    class ProviderRefundException extends DomainException {

        public ProviderRefundException(String message) {
            super("PROVIDER_REFUND_FAILED", message);
        }
    }
}
