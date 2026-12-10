package com.payops.billing.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.billing.application.port.input.PlanLimitUseCase;
import com.payops.billing.application.port.output.TenantDirectory;
import com.payops.billing.domain.BillingPeriod;
import com.payops.billing.domain.Plan;
import com.payops.billing.domain.UsageMetric;
import com.payops.shared.application.Actor;
import com.payops.shared.domain.QuotaExceededException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

/**
 * Enforces plan limits. Deliberately depends on nothing that reads usage, so the modules
 * that call it (identity, intelligence) can also be read by {@link BillingService}.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlanLimitService implements PlanLimitUseCase {

    private final PlanResolver plans;
    private final TenantDirectory tenants;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    public Instant currentPeriodStart(long organizationId) {
        return BillingPeriod.containing(clock.instant(), tenants.timeZone(organizationId)).start();
    }

    @Override
    public boolean allows(long organizationId, UsageMetric metric, long projectedTotal) {
        Plan plan = plans.current(organizationId);
        return !plan.enforces(metric) || projectedTotal <= plan.limitOf(metric);
    }

    @Override
    public void require(Actor actor, UsageMetric metric, long projectedTotal) {
        Plan plan = plans.current(actor.organizationId());
        if (!plan.enforces(metric) || projectedTotal <= plan.limitOf(metric)) {
            return;
        }
        long limit = plan.limitOf(metric);
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.isSystem() ? null : actor.userId(),
                actor.email(), AuditAction.PLAN_LIMIT_REACHED, "PLAN", plan.code(), AuditOutcome.DENIED, null, null,
                Map.of("metric", metric.name(), "limit", String.valueOf(limit),
                        "requested", String.valueOf(projectedTotal)), clock.instant()));
        throw new QuotaExceededException(metric.name(), limit,
                "Your " + plan.code() + " plan allows " + limit + " " + describe(metric) + ". Upgrade the plan to add more.");
    }

    private static String describe(UsageMetric metric) {
        return switch (metric) {
            case SEATS -> "users";
            case AI_TOKENS -> "AI tokens per month";
            case PAYMENTS -> "payments per month";
        };
    }
}
