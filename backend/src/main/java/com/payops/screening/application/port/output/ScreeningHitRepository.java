package com.payops.screening.application.port.output;

import com.payops.screening.domain.HitStatus;
import com.payops.screening.domain.ScreeningHit;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ScreeningHitRepository {

    void saveAll(List<ScreeningHit> hits);

    Optional<ScreeningHit> find(long organizationId, long id);

    PageResult<ScreeningHit> search(long organizationId, HitStatus status, PageQuery page);

    /** Records a decision on an OPEN hit. @return false when the hit was no longer OPEN */
    boolean decide(long organizationId, long id, HitStatus decision, String reviewer, String note, Instant at);

    /** Hits of a payment that are still OPEN or were CONFIRMED. */
    long countUnresolved(long organizationId, String paymentReference);
}
