package com.payops.connector.application.port.output;

import com.payops.connector.domain.ProviderConnection;
import com.payops.payment.domain.Money;

/** Outbound calls to a provider's API with the connection's API key. */
public interface ProviderGateway {

    /** @throws GatewayException with a message free of secrets and raw provider payloads */
    RefundSubmission refund(ProviderConnection connection, String externalPaymentId, Money amount,
                            String idempotencyKey);

    enum RefundState {
        SUCCEEDED,
        PENDING
    }

    record RefundSubmission(String externalRefundId, RefundState status) {
    }

    class GatewayException extends RuntimeException {

        public GatewayException(String message) {
            super(message);
        }
    }
}
