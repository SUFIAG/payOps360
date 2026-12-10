package com.payops.refund.application.port.input;

import com.payops.refund.domain.Refund;
import com.payops.refund.domain.RefundStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.math.BigDecimal;
import java.util.List;

/** Maker-checker refunds of settled payments. */
public interface RefundUseCase {

    Refund request(Actor actor, String paymentReference, RequestCommand command, RequestContext context);

    List<Refund> forPayment(long organizationId, String paymentReference);

    PageResult<Refund> search(long organizationId, RefundStatus status, PageQuery page);

    /**
     * Approves a REQUESTED refund (by someone other than the requester) and submits it to the
     * provider. Approving a refund left APPROVED by an interrupted submission retries the
     * submission with the same idempotency key.
     */
    Refund approve(Actor actor, long refundId, RequestContext context);

    Refund reject(Actor actor, long refundId, String reason, RequestContext context);

    /** {@code currency} is optional; when given it must equal the payment currency. */
    record RequestCommand(BigDecimal amount, String currency, String reason) {
    }
}
