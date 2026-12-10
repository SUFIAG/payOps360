package com.payops.billing.adapter.output.usage;

import com.payops.billing.application.port.output.UsageSource;
import com.payops.identity.application.port.input.OrganizationDirectoryUseCase;
import com.payops.intelligence.application.port.input.AiUsageUseCase;
import com.payops.payment.application.port.input.PaymentQueryUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Usage read from the owning modules through their input ports. */
@Component
@RequiredArgsConstructor
class UsageSourceAdapter implements UsageSource {

    private final PaymentQueryUseCase payments;
    private final AiUsageUseCase ai;
    private final OrganizationDirectoryUseCase organizations;

    @Override
    public long paymentsCreated(long organizationId, Instant from, Instant to) {
        return payments.countCreated(organizationId, from, to);
    }

    @Override
    public long aiTokens(long organizationId, Instant from, Instant to) {
        return ai.tokensUsed(organizationId, from, to);
    }

    @Override
    public long seatsInUse(long organizationId) {
        return organizations.seatsInUse(organizationId);
    }
}
