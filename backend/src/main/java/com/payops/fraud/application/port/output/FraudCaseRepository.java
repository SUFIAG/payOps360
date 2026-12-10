package com.payops.fraud.application.port.output;

import com.payops.fraud.application.port.input.FraudReviewUseCase.CaseFilter;
import com.payops.fraud.domain.CaseStatus;
import com.payops.fraud.domain.FraudCase;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.Instant;
import java.util.Optional;

public interface FraudCaseRepository {

    FraudCase insert(FraudCase fraudCase);

    Optional<FraudCase> find(long organizationId, long id);

    PageResult<FraudCase> search(long organizationId, CaseFilter filter, PageQuery page);

    /** Moves a PENDING case to APPROVED / DECLINED; false when it was no longer PENDING. */
    boolean decide(long organizationId, long id, CaseStatus status, String reviewer, String note, Instant at);
}
