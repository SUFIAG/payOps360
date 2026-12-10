package com.payops.refund.application.port.output;

import com.payops.refund.domain.Refund;
import com.payops.refund.domain.RefundStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.util.List;
import java.util.Optional;

public interface RefundRepository {

    Refund insert(Refund refund);

    /** Optimistic update: fails with a concurrent-update error when the version moved on. */
    Refund update(Refund refund);

    Optional<Refund> findById(long organizationId, long id);

    Optional<Refund> findByExternalId(long organizationId, String externalRefundId);

    List<Refund> forPayment(long organizationId, String paymentReference);

    PageResult<Refund> search(long organizationId, RefundStatus status, PageQuery page);

    /** Serialises refund decisions on one payment until the transaction ends. */
    void lockPayment(long organizationId, String paymentReference);
}
