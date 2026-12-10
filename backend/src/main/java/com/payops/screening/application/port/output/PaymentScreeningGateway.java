package com.payops.screening.application.port.output;

import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

/** Applies screening decisions to payments (payment module). */
public interface PaymentScreeningGateway {

    PaymentOutcome confirmMatch(Actor actor, String paymentReference, RequestContext context);

    PaymentOutcome clear(Actor actor, String paymentReference, RequestContext context);

    record PaymentOutcome(boolean found, String screeningStatus, String paymentStatus, String note) {
    }
}
