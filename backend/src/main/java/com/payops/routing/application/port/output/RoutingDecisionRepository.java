package com.payops.routing.application.port.output;

import com.payops.routing.domain.RoutingDecision;

import java.util.Optional;

public interface RoutingDecisionRepository {

    /** Stores the decision and its attempts; returns the new id. */
    long save(RoutingDecision decision);

    void attachPayment(long organizationId, long decisionId, String paymentReference);

    Optional<RoutingDecision> findLatestByPayment(long organizationId, String paymentReference);
}
