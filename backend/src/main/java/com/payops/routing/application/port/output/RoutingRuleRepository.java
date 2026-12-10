package com.payops.routing.application.port.output;

import com.payops.routing.domain.RoutingRule;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface RoutingRuleRepository {

    List<RoutingRule> findAll(long organizationId);

    Optional<RoutingRule> find(long organizationId, long id);

    RoutingRule insert(RoutingRule rule, String actor);

    /** @return the stored rule, or empty when the version no longer matches */
    Optional<RoutingRule> update(RoutingRule rule, String actor);

    boolean delete(long organizationId, long id);

    void updatePriorities(long organizationId, Map<Long, Integer> priorities, String actor);
}
