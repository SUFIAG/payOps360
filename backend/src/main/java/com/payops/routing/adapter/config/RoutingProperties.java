package com.payops.routing.adapter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * Smart routing (payops.routing.*).
 *
 * @param maxAttempts        providers tried per payment, including the first (failover limit)
 * @param retryableCodes     failure codes that mean the provider could not process the payment; they
 *                           trigger failover and count towards the circuit breaker
 * @param failureThreshold   consecutive retryable failures that open a provider's circuit
 * @param failureWindow      only failures this recent count
 * @param coolDown           how long a circuit stays open before it half-opens for a trial
 * @param outcomeSample      recent outcomes per provider the breaker looks at
 */
@ConfigurationProperties(prefix = "payops.routing")
public record RoutingProperties(
        @DefaultValue("3") int maxAttempts,
        @DefaultValue({"PROCESSOR_TIMEOUT", "ISSUER_UNAVAILABLE", "PROVIDER_UNAVAILABLE", "PROVIDER_ERROR",
                "GATEWAY_TIMEOUT", "TIMEOUT", "NETWORK_ERROR", "SERVICE_UNAVAILABLE", "RATE_LIMITED"})
        List<String> retryableCodes,
        @DefaultValue("5") int failureThreshold,
        @DefaultValue("10m") Duration failureWindow,
        @DefaultValue("60s") Duration coolDown,
        @DefaultValue("50") int outcomeSample) {
}
