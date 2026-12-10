package com.payops.fraud.application.port.input;

import com.payops.fraud.domain.CaseStatus;
import com.payops.fraud.domain.FraudCase;
import com.payops.fraud.domain.FraudDecision;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

/** The fraud review queue. */
public interface FraudReviewUseCase {

    /** Cases of the organisation, newest first; null filters mean all. */
    PageResult<FraudCase> cases(long organizationId, CaseFilter filter, PageQuery page);

    /**
     * Approves (the payment's fraud hold is lifted and it continues) or declines (the payment
     * fails with FRAUD_DECLINED) a PENDING case. A note is mandatory; four-eyes is not required.
     */
    ReviewResult review(Actor actor, long caseId, boolean approve, String note, RequestContext context);

    record CaseFilter(CaseStatus status, FraudDecision decision, String paymentReference, String customerRef) {
    }

    /**
     * @param paymentFound  false when the payment no longer exists
     * @param paymentStatus the payment's lifecycle status after the decision
     * @param paymentNote   what happened to the payment, in plain words
     */
    record ReviewResult(FraudCase fraudCase, boolean paymentFound, String paymentStatus, String paymentNote) {
    }
}
