package com.payops.fraud.adapter.output.payment;

import com.payops.fraud.application.port.input.FraudScreeningUseCase;
import com.payops.payment.application.port.output.FraudCheckPort;
import com.payops.payment.domain.FraudVerdict;
import com.payops.payment.domain.PaymentFraudDecision;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Implements the payment module's fraud port with the fraud rules engine. */
@Component
@RequiredArgsConstructor
class FraudCheckAdapter implements FraudCheckPort {

    private final FraudScreeningUseCase screening;

    @Override
    public FraudVerdict check(FraudInput in) {
        FraudScreeningUseCase.Verdict v = screening.screen(new FraudScreeningUseCase.Request(in.organizationId(),
                in.paymentReference(), in.customerRef(), in.amount(), in.currency(), in.country(), in.cardBin(),
                in.customerEmail(), in.modelScore(), in.at(), in.actorUserId(), in.actorEmail()));
        return new FraudVerdict(PaymentFraudDecision.valueOf(v.decision()), v.score(), v.ruleSetVersion(),
                v.reasons());
    }
}
