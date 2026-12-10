package com.payops.billing.application.port.input;

import com.payops.billing.domain.UsageMetric;
import com.payops.shared.application.Actor;

import java.time.Instant;

/**
 * Plan limits for other modules. Callers pass the usage they would reach, so this port
 * never has to call back into them.
 */
public interface PlanLimitUseCase {

    /** Start of the organisation's current billing period (a month in its time zone). */
    Instant currentPeriodStart(long organizationId);

    /** True when {@code projectedTotal} stays within the plan's limit for {@code metric}. */
    boolean allows(long organizationId, UsageMetric metric, long projectedTotal);

    /**
     * Throws {@link com.payops.shared.domain.QuotaExceededException} (and audits the refusal)
     * when {@code projectedTotal} exceeds the limit.
     */
    void require(Actor actor, UsageMetric metric, long projectedTotal);
}
