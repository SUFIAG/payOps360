package com.payops.refund.adapter.output.bridge;

import com.payops.connector.application.port.input.ProviderRefundUseCase;
import com.payops.refund.application.port.output.RefundGateway;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Optional;

/** Executes refunds through the connector module's input port. */
@Component
@RequiredArgsConstructor
class RefundGatewayAdapter implements RefundGateway {

    private final ProviderRefundUseCase connectors;

    @Override
    public Optional<Result> submit(long organizationId, String providerCode, String paymentReference,
                                   BigDecimal amount, String currency, String idempotencyKey) {
        try {
            return connectors.submitRefund(organizationId, providerCode, paymentReference, amount, currency,
                    idempotencyKey).map(s -> new Result(s.externalRefundId(), s.succeeded()));
        } catch (ProviderRefundUseCase.ProviderRefundException e) {
            throw new GatewayRejected(e.getMessage());
        }
    }
}
