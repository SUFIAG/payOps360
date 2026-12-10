package com.payops.refund.application.port.input;

import com.payops.refund.domain.Dispute;
import com.payops.refund.domain.DisputeStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.math.BigDecimal;
import java.time.Instant;

public interface DisputeUseCase {

    PageResult<Dispute> search(long organizationId, DisputeStatus status, PageQuery page);

    Dispute get(long organizationId, long id);

    Dispute open(Actor actor, OpenCommand command, RequestContext context);

    Dispute submitEvidence(Actor actor, long id, String note, RequestContext context);

    /** LOST or ACCEPTED moves the payment from SETTLED to CHARGEBACK when that transition is legal. */
    Dispute resolve(Actor actor, long id, DisputeStatus outcome, RequestContext context);

    record OpenCommand(String paymentReference, String reasonCode, BigDecimal amount, Instant dueBy) {
    }
}
