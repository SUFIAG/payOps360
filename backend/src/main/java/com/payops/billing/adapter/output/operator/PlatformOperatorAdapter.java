package com.payops.billing.adapter.output.operator;

import com.payops.billing.application.port.output.PlatformOperator;
import com.payops.ops.application.port.output.OperatorOrganization;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Uses the ops module's configured platform operator organisation. */
@Component
@RequiredArgsConstructor
class PlatformOperatorAdapter implements PlatformOperator {

    private final OperatorOrganization operator;

    @Override
    public boolean is(long organizationId) {
        return operator.id().isPresent() && operator.id().getAsLong() == organizationId;
    }
}
