package com.payops.connector.adapter.output.bridge;

import com.payops.connector.application.port.output.PaymentLedger;
import com.payops.payment.application.port.input.PaymentCommandUseCase;
import com.payops.payment.application.port.input.PaymentQueryUseCase;
import com.payops.payment.domain.PaymentMethod;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Bridges the connector to the payment module's input ports, acting as the tenant's system actor. */
@Component
@RequiredArgsConstructor
class PaymentLedgerAdapter implements PaymentLedger {

    private final PaymentCommandUseCase commands;
    private final PaymentQueryUseCase queries;

    @Override
    public String create(long organizationId, NewPayment p) {
        PaymentCommandUseCase.IngestCommand command = new PaymentCommandUseCase.IngestCommand(p.idempotencyKey(),
                p.merchantReference(), p.amount(), p.currency(), p.providerCode(), p.customerRef(), PaymentMethod.CARD,
                p.cardLast4(), p.country(), p.outcome(), p.failureCode(), p.failureMessage(), null);
        return commands.ingest(Actor.system(organizationId), command, RequestContext.internal())
                .payment().reference();
    }

    @Override
    public Optional<PaymentStatus> status(long organizationId, String reference) {
        try {
            return Optional.of(queries.get(organizationId, reference).payment().status());
        } catch (NotFoundException e) {
            return Optional.empty();
        }
    }

    @Override
    public void transition(long organizationId, String reference, PaymentStatus status, String reason,
                           String failureCode, String failureMessage) {
        commands.changeStatus(Actor.system(organizationId), reference,
                new PaymentCommandUseCase.StatusChangeCommand(status, reason, failureCode, failureMessage, null),
                RequestContext.internal());
    }
}
