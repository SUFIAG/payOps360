package com.payops.routing.domain;

import com.payops.shared.domain.DomainException;

import java.util.Locale;

/**
 * One provider a rule may route to. The weight (percent) is used only by the WEIGHTED strategy.
 */
public record RoutingTarget(String providerCode, int weight) {

    public RoutingTarget {
        if (providerCode == null || providerCode.isBlank() || providerCode.length() > 60) {
            throw new DomainException("INVALID_ROUTING_RULE", "Every target needs a provider code (max 60 characters)");
        }
        providerCode = providerCode.trim();
        if (weight < 0 || weight > 100) {
            throw new DomainException("INVALID_ROUTING_RULE", "Target weights must be between 0 and 100");
        }
    }

    String key() {
        return providerCode.toLowerCase(Locale.ROOT);
    }
}
