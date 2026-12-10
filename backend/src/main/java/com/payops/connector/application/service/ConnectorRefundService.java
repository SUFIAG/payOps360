package com.payops.connector.application.service;

import com.payops.connector.application.port.input.ProviderRefundUseCase;
import com.payops.connector.application.port.output.ConnectionRepository;
import com.payops.connector.application.port.output.PaymentLinkRepository;
import com.payops.connector.application.port.output.ProviderGateway;
import com.payops.connector.application.port.output.ProviderLookup;
import com.payops.connector.domain.ProviderConnection;
import com.payops.payment.domain.Money;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Optional;

/** Outbound refunds. Deliberately not transactional: it performs a network call. */
@Service
@RequiredArgsConstructor
public class ConnectorRefundService implements ProviderRefundUseCase {

    private final ProviderLookup providers;
    private final ConnectionRepository connections;
    private final PaymentLinkRepository links;
    private final ProviderGateway gateway;

    @Override
    public Optional<Submission> submitRefund(long organizationId, String providerCode, String paymentReference,
                                             BigDecimal amount, String currency, String idempotencyKey) {
        if (providerCode == null) {
            return Optional.empty();
        }
        Optional<ProviderConnection> connection = providers.byCode(organizationId, providerCode)
                .flatMap(p -> connections.findByProvider(organizationId, p.id()))
                .filter(c -> c.active() && c.hasApiKey());
        if (connection.isEmpty()) {
            return Optional.empty();
        }
        Optional<String> externalId = links.externalPaymentId(organizationId, connection.get().id(), paymentReference);
        if (externalId.isEmpty()) {
            return Optional.empty();
        }
        try {
            ProviderGateway.RefundSubmission submission = gateway.refund(connection.get(), externalId.get(),
                    new Money(amount, currency), idempotencyKey);
            return Optional.of(new Submission(submission.externalRefundId(),
                    submission.status() == ProviderGateway.RefundState.SUCCEEDED));
        } catch (ProviderGateway.GatewayException e) {
            throw new ProviderRefundException(e.getMessage());
        }
    }
}
