package com.payops.refund.application.port.output;

import java.math.BigDecimal;
import java.util.Optional;

/** Executes an approved refund at the payment's provider, when PayOps360 is connected to it. */
public interface RefundGateway {

    /**
     * @return empty when no connection can execute the refund (it must then be done outside PayOps360)
     * @throws GatewayRejected with a message safe to store and show
     */
    Optional<Result> submit(long organizationId, String providerCode, String paymentReference, BigDecimal amount,
                            String currency, String idempotencyKey);

    record Result(String externalRefundId, boolean succeeded) {
    }

    class GatewayRejected extends RuntimeException {

        public GatewayRejected(String message) {
            super(message);
        }
    }
}
