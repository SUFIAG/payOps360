package com.payops.refund.application.port.output;

import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.math.BigDecimal;
import java.util.Optional;

/** The payment module, as the refund module needs it. */
public interface PaymentAccess {

    Optional<PaymentFacts> find(long organizationId, String reference);

    void transition(Actor actor, String reference, PaymentStatus status, String reason, RequestContext context);

    record PaymentFacts(String reference, PaymentStatus status, BigDecimal amount, String currency,
                        String providerCode) {
    }
}
