package com.payops.refund.adapter.output.bridge;

import com.payops.payment.application.port.input.PaymentCommandUseCase;
import com.payops.payment.application.port.input.PaymentQueryUseCase;
import com.payops.payment.application.port.input.PaymentView;
import com.payops.payment.domain.PaymentStatus;
import com.payops.refund.application.port.output.PaymentAccess;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Bridges the refund module to the payment module through its input ports. */
@Component
@RequiredArgsConstructor
class PaymentAccessAdapter implements PaymentAccess {

    private final PaymentQueryUseCase queries;
    private final PaymentCommandUseCase commands;

    @Override
    public Optional<PaymentFacts> find(long organizationId, String reference) {
        try {
            PaymentView p = queries.get(organizationId, reference).payment();
            return Optional.of(new PaymentFacts(p.reference(), p.status(), p.amount(), p.currency(), p.providerCode()));
        } catch (NotFoundException e) {
            return Optional.empty();
        }
    }

    @Override
    public void transition(Actor actor, String reference, PaymentStatus status, String reason,
                           RequestContext context) {
        commands.changeStatus(actor, reference,
                new PaymentCommandUseCase.StatusChangeCommand(status, reason, null, null, null), context);
    }
}
