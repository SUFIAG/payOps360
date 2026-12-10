package com.payops.identity.adapter.output.billing;

import com.payops.billing.application.port.input.PlanLimitUseCase;
import com.payops.billing.domain.UsageMetric;
import com.payops.identity.application.port.output.SeatAllowance;
import com.payops.shared.application.Actor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SeatAllowanceAdapter implements SeatAllowance {

    private final PlanLimitUseCase limits;

    @Override
    public void require(Actor actor, long seatsAfterChange) {
        limits.require(actor, UsageMetric.SEATS, seatsAfterChange);
    }
}
