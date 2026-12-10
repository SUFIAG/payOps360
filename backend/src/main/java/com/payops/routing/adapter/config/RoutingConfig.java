package com.payops.routing.adapter.config;

import com.payops.routing.application.service.RoutingSettings;
import com.payops.routing.domain.CircuitBreakerPolicy;
import com.payops.routing.domain.FailoverPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.HashSet;

@Configuration
class RoutingConfig {

    @Bean
    RoutingSettings routingSettings(RoutingProperties properties) {
        return new RoutingSettings(
                new FailoverPolicy(properties.maxAttempts(), new HashSet<>(properties.retryableCodes())),
                new CircuitBreakerPolicy(properties.failureThreshold(), properties.failureWindow(), properties.coolDown()),
                Math.max(properties.failureThreshold(), properties.outcomeSample()));
    }
}
