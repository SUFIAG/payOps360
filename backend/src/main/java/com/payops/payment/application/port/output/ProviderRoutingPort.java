package com.payops.payment.application.port.output;

import com.payops.payment.domain.PaymentMethod;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;

/**
 * Smart routing: picks the provider of a payment created without an explicit provider code
 * (or with {@code "AUTO"}). Implemented by the routing module.
 */
public interface ProviderRoutingPort {

    String AUTO = "AUTO";

    /** Used when no routing module is wired in: AUTO payments are rejected. */
    ProviderRoutingPort UNAVAILABLE = new ProviderRoutingPort() {
        @Override
        public Route route(RouteRequest request) {
            throw new DomainException("ROUTING_UNAVAILABLE", "Smart routing is not available; give a provider code");
        }

        @Override
        public void recordRouted(Actor actor, long decisionId, String paymentReference, RequestContext context) {
            // nothing to record
        }
    };

    static boolean isAuto(String providerCode) {
        return providerCode == null || providerCode.isBlank() || AUTO.equalsIgnoreCase(providerCode.trim());
    }

    /**
     * Chooses the provider and stores the decision.
     *
     * @throws DomainException NO_ROUTE when no provider is eligible
     */
    Route route(RouteRequest request);

    /** Links the stored decision to the created payment (and audits PAYMENT_ROUTED). */
    void recordRouted(Actor actor, long decisionId, String paymentReference, RequestContext context);

    /**
     * @param routingKey          stable key of the payment for weighted splits
     * @param reportedFailureCode failure code the caller already got from the first provider, if any
     */
    record RouteRequest(long organizationId, BigDecimal amount, String currency, PaymentMethod method, String country,
                        String customerRef, String routingKey, String reportedFailureCode) {
    }

    /**
     * @param failedOver true when the first provider failed with a retryable reason and the payment
     *                   moved to another one; the reported failure then belongs to the previous provider
     */
    record Route(long decisionId, String providerCode, boolean failedOver) {
    }
}
