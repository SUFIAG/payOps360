package com.payops.routing.application.service;

import com.payops.routing.domain.CircuitBreakerPolicy;
import com.payops.routing.domain.FailoverPolicy;

/** @param outcomeSample how many recent outcomes per provider the circuit breaker looks at */
public record RoutingSettings(FailoverPolicy failover, CircuitBreakerPolicy circuitBreaker, int outcomeSample) {
}
