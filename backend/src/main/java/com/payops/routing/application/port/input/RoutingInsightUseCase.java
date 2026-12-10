package com.payops.routing.application.port.input;

import com.payops.routing.domain.CircuitState;
import com.payops.routing.domain.ProviderHealth;
import com.payops.routing.domain.RoutingAttempt;
import com.payops.routing.domain.RoutingContext;
import com.payops.routing.domain.RoutingDecision;
import com.payops.routing.domain.RoutingPlan;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/** Read-side of routing: what-if simulation, provider routing status, stored decisions. */
public interface RoutingInsightUseCase {

    /**
     * Routes a hypothetical payment without storing anything.
     *
     * @param simulatedFailureCode optional failure the first provider is assumed to report, to preview failover
     */
    Simulation simulate(long organizationId, RoutingContext payment, String simulatedFailureCode);

    List<ProviderRoutingStatus> providerStatus(long organizationId);

    /** The latest routing decision of a payment; empty when it was not routed automatically. */
    Optional<RoutingDecision> decisionFor(long organizationId, String paymentReference);

    /** @param chosenProvider null when no provider is eligible */
    record Simulation(String chosenProvider, RoutingPlan plan, List<RoutingAttempt> attempts) {
    }

    record ProviderRoutingStatus(String code, String name, boolean active, ProviderHealth health,
                                 BigDecimal successRate, CircuitState circuit) {
    }
}
