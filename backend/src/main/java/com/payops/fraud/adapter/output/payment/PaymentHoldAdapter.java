package com.payops.fraud.adapter.output.payment;

import com.payops.fraud.application.port.output.PaymentHoldGateway;
import com.payops.payment.application.port.input.PaymentCommandUseCase;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Bridges fraud review decisions to the payment module through its input port. */
@Component
@RequiredArgsConstructor
class PaymentHoldAdapter implements PaymentHoldGateway {

    private final PaymentCommandUseCase payments;

    @Override
    public HoldOutcome resolve(Actor actor, String paymentReference, boolean approve, String note,
                               RequestContext context) {
        try {
            PaymentCommandUseCase.FraudHoldResult result = payments.resolveFraudHold(actor, paymentReference,
                    approve, note, context);
            return new HoldOutcome(true, result.payment().status().name(), result.note());
        } catch (NotFoundException e) {
            return new HoldOutcome(false, null, "Payment " + paymentReference + " no longer exists");
        }
    }
}
