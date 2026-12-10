package com.payops.schedule.application.port.output;

import com.payops.schedule.domain.PaymentTemplate;
import com.payops.shared.application.Actor;

/** Creates the payments of schedule occurrences through the payment module. */
public interface ScheduledPaymentPort {

    boolean providerExists(long organizationId, String providerCode);

    /**
     * Creates (or, for a repeated idempotency key, returns) the payment in its own transaction,
     * so a rejection never rolls back the caller's run bookkeeping.
     *
     * @return the payment reference
     * @throws PaymentRejected when the payment module refuses the payment
     */
    String create(Actor actor, String idempotencyKey, String merchantReference, PaymentTemplate template);

    class PaymentRejected extends RuntimeException {

        public PaymentRejected(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
