package com.payops.routing.application.port.input;

import com.payops.routing.domain.RoutingConditions;
import com.payops.routing.domain.RoutingRule;
import com.payops.routing.domain.RoutingStrategy;
import com.payops.routing.domain.RoutingTarget;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.util.List;

/** Administration of a tenant's routing rules. Every change is audited (ROUTING_RULE_CHANGED). */
public interface RoutingRuleUseCase {

    /** All rules, in evaluation order (default rule last). */
    List<RoutingRule> list(long organizationId);

    /** New rules are appended after the existing ones. */
    RoutingRule create(Actor actor, RuleCommand command, RequestContext context);

    /** @throws com.payops.shared.domain.ConflictException when {@code command.version()} is stale */
    RoutingRule update(Actor actor, long id, RuleCommand command, RequestContext context);

    void delete(Actor actor, long id, RequestContext context);

    /** Re-numbers priorities to follow {@code orderedIds}, which must name every non-default rule exactly once. */
    List<RoutingRule> reorder(Actor actor, List<Long> orderedIds, RequestContext context);

    /** @param version expected version for updates (optimistic locking), null to skip the check */
    record RuleCommand(String name, boolean enabled, boolean defaultRule, RoutingConditions conditions,
                       RoutingStrategy strategy, List<RoutingTarget> targets, Long version) {
    }
}
