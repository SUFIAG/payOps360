package com.payops.intelligence.adapter.output.billing;

import com.payops.billing.application.port.input.PlanLimitUseCase;
import com.payops.billing.domain.UsageMetric;
import com.payops.intelligence.application.port.output.AiAllowancePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@RequiredArgsConstructor
class AiAllowanceAdapter implements AiAllowancePort {

    private final PlanLimitUseCase limits;

    @Override
    public Instant periodStart(long organizationId) {
        return limits.currentPeriodStart(organizationId);
    }

    @Override
    public boolean allows(long organizationId, long tokensUsedInPeriod) {
        // Strictly below the limit: the next call would add tokens on top.
        return limits.allows(organizationId, UsageMetric.AI_TOKENS, tokensUsedInPeriod + 1);
    }
}
