package com.payops.routing.application.port.input;

import com.payops.routing.domain.RoutingContext;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

/** Routing of real payments (called by the payment module through its routing port). */
public interface PaymentRoutingUseCase {

    /**
     * Picks the provider of a new payment and stores the decision (not yet linked to a payment).
     *
     * @param reportedFailureCode failure code the caller already received from the first provider, if any;
     *                            a retryable one fails over to the next candidate
     * @throws com.payops.shared.domain.DomainException NO_ROUTE when no provider is eligible
     */
    PaymentRoute route(long organizationId, RoutingContext payment, String reportedFailureCode);

    /** Links a stored decision to the payment it produced and audits PAYMENT_ROUTED. */
    void attach(Actor actor, long decisionId, String paymentReference, RequestContext context);

    record PaymentRoute(long decisionId, String providerCode, boolean failedOver, String ruleName) {
    }
}
