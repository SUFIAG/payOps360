package com.payops.screening.adapter.output.payment;

import com.payops.payment.application.port.input.PaymentCommandUseCase;
import com.payops.payment.application.port.input.PaymentCommandUseCase.ScreeningDecisionResult;
import com.payops.screening.application.port.output.PaymentScreeningGateway;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Bridges screening decisions to the payment module through its input port. */
@Component
@RequiredArgsConstructor
class PaymentScreeningAdapter implements PaymentScreeningGateway {

    private final PaymentCommandUseCase payments;

    @Override
    public PaymentOutcome confirmMatch(Actor actor, String paymentReference, RequestContext context) {
        return apply(actor, paymentReference, true, context);
    }

    @Override
    public PaymentOutcome clear(Actor actor, String paymentReference, RequestContext context) {
        return apply(actor, paymentReference, false, context);
    }

    private PaymentOutcome apply(Actor actor, String reference, boolean confirmed, RequestContext context) {
        try {
            ScreeningDecisionResult result = payments.applyScreeningDecision(actor, reference, confirmed, context);
            return new PaymentOutcome(true,
                    result.payment().screeningStatus() == null ? null : result.payment().screeningStatus().name(),
                    result.payment().status().name(), result.note());
        } catch (NotFoundException e) {
            return new PaymentOutcome(false, null, null, "Payment " + reference + " no longer exists");
        }
    }
}
