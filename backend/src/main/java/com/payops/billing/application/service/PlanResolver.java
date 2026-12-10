package com.payops.billing.application.service;

import com.payops.billing.application.port.output.BillingRepository;
import com.payops.billing.domain.Plan;
import com.payops.billing.domain.Subscription;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Finds the plan an organisation is on, falling back to the configured default plan. */
@Component
@RequiredArgsConstructor
class PlanResolver {

    private final BillingRepository billing;
    private final BillingSettings settings;

    Plan current(long organizationId) {
        return planOrDefault(billing.currentSubscription(organizationId).map(Subscription::planCode).orElse(null));
    }

    Plan at(long organizationId, Instant instant) {
        return planOrDefault(billing.subscriptionAt(organizationId, instant).map(Subscription::planCode).orElse(null));
    }

    private Plan planOrDefault(String code) {
        String wanted = code != null ? code : settings.defaultPlan();
        return billing.plan(wanted)
                .orElseThrow(() -> new IllegalStateException("Billing plan " + wanted + " does not exist"));
    }
}
