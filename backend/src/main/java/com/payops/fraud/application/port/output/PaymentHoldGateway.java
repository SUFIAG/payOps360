package com.payops.fraud.application.port.output;

import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

/** Applies a fraud reviewer's decision to the held payment. */
public interface PaymentHoldGateway {

    HoldOutcome resolve(Actor actor, String paymentReference, boolean approve, String note, RequestContext context);

    /** @param found false when the payment no longer exists */
    record HoldOutcome(boolean found, String paymentStatus, String note) {
    }
}
