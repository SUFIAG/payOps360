package com.payops.routing.adapter.output.payment;

import com.payops.payment.application.port.output.ProviderRoutingPort;
import com.payops.routing.application.port.input.PaymentRoutingUseCase;
import com.payops.routing.domain.RoutingContext;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Implements the payment module's routing port with the routing module's use case. */
@Component
@RequiredArgsConstructor
class PaymentRoutingAdapter implements ProviderRoutingPort {

    private final PaymentRoutingUseCase routing;

    @Override
    public Route route(RouteRequest request) {
        PaymentRoutingUseCase.PaymentRoute route = routing.route(request.organizationId(),
                new RoutingContext(request.amount(), request.currency(),
                        request.method() == null ? null : request.method().name(), request.country(),
                        request.customerRef(), request.routingKey()),
                request.reportedFailureCode());
        return new Route(route.decisionId(), route.providerCode(), route.failedOver());
    }

    @Override
    public void recordRouted(Actor actor, long decisionId, String paymentReference, RequestContext context) {
        routing.attach(actor, decisionId, paymentReference, context);
    }
}
