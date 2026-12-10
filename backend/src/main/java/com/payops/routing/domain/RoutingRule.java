package com.payops.routing.domain;

import com.payops.shared.domain.DomainException;

import java.time.Instant;
import java.util.List;

/**
 * A tenant's routing rule. Rules are evaluated in ascending {@link #priority}; the first enabled
 * rule whose conditions match decides the candidates. The default rule (at most one) has no
 * conditions and applies when no other rule matches.
 */
public record RoutingRule(Long id, long organizationId, String name, int priority, boolean enabled,
                          boolean defaultRule, RoutingConditions conditions, RoutingStrategy strategy,
                          List<RoutingTarget> targets, String updatedBy, Instant updatedAt, long version) {

    public static final int MAX_TARGETS = 10;

    public RoutingRule {
        if (name == null || name.isBlank() || name.trim().length() > 120) {
            throw new DomainException("INVALID_ROUTING_RULE", "A rule needs a name of at most 120 characters");
        }
        name = name.trim();
        if (strategy == null) {
            throw new DomainException("INVALID_ROUTING_RULE", "A rule needs a strategy");
        }
        conditions = conditions == null ? RoutingConditions.none() : conditions;
        if (defaultRule && !conditions.isEmpty()) {
            throw new DomainException("INVALID_ROUTING_RULE", "The default rule cannot have conditions");
        }
        if (targets == null || targets.isEmpty() || targets.size() > MAX_TARGETS) {
            throw new DomainException("INVALID_ROUTING_RULE",
                    "A rule needs between 1 and " + MAX_TARGETS + " target providers");
        }
        targets = List.copyOf(targets);
        if (targets.stream().map(RoutingTarget::key).distinct().count() != targets.size()) {
            throw new DomainException("INVALID_ROUTING_RULE", "Each provider may appear only once in a rule");
        }
        if (strategy == RoutingStrategy.WEIGHTED) {
            if (targets.stream().anyMatch(t -> t.weight() <= 0)) {
                throw new DomainException("INVALID_ROUTING_RULE", "Every target of a weighted rule needs a weight above 0");
            }
            if (targets.stream().mapToInt(RoutingTarget::weight).sum() != 100) {
                throw new DomainException("INVALID_ROUTING_RULE", "The weights of a weighted rule must add up to 100");
            }
        }
    }

    /** True when this (non-default) rule is enabled and the payment meets its conditions. */
    public boolean appliesTo(RoutingContext payment) {
        return enabled && conditions.matches(payment);
    }

    public RoutingRule withPriority(int newPriority) {
        return new RoutingRule(id, organizationId, name, newPriority, enabled, defaultRule, conditions, strategy,
                targets, updatedBy, updatedAt, version);
    }
}
