package com.payops.screening.application.port.input;

import com.payops.screening.domain.HitStatus;
import com.payops.screening.domain.ScreeningHit;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

/** Compliance review of screening hits. */
public interface ScreeningReviewUseCase {

    /** Hits of the actor's organisation, newest first; {@code status} null means all. */
    PageResult<ScreeningHit> hits(long organizationId, HitStatus status, PageQuery page);

    /**
     * Records a decision (FALSE_POSITIVE or CONFIRMED) with a mandatory note. A confirmed match
     * marks the payment CONFIRMED_MATCH and stops it when it is still in flight and the state
     * machine allows it. When the last open hit of a payment is cleared, the payment becomes CLEAR.
     */
    ReviewResult review(Actor actor, long hitId, HitStatus decision, String note, RequestContext context);

    /**
     * @param paymentFound          false when the payment no longer exists (e.g. removed by retention)
     * @param paymentScreeningStatus the payment's screening status after the decision, null if unchanged/unknown
     * @param paymentStatus          the payment's lifecycle status after the decision
     * @param paymentNote            what happened to the payment, in plain words
     */
    record ReviewResult(ScreeningHit hit, boolean paymentFound, String paymentScreeningStatus, String paymentStatus,
                        String paymentNote) {
    }
}
