package com.payops.refund.application.port.output;

import com.payops.refund.domain.Dispute;
import com.payops.refund.domain.DisputeStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.util.Optional;

public interface DisputeRepository {

    Dispute insert(Dispute dispute);

    Dispute update(Dispute dispute);

    Optional<Dispute> findById(long organizationId, long id);

    Optional<Dispute> findByExternalId(long organizationId, String externalDisputeId);

    PageResult<Dispute> search(long organizationId, DisputeStatus status, PageQuery page);
}
