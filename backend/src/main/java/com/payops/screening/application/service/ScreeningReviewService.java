package com.payops.screening.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.screening.application.port.input.ScreeningReviewUseCase;
import com.payops.screening.application.port.output.PaymentScreeningGateway;
import com.payops.screening.application.port.output.PaymentScreeningGateway.PaymentOutcome;
import com.payops.screening.application.port.output.ScreeningHitRepository;
import com.payops.screening.domain.HitStatus;
import com.payops.screening.domain.ScreeningHit;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional
public class ScreeningReviewService implements ScreeningReviewUseCase {

    private static final int MAX_NOTE = 1000;

    private final ScreeningHitRepository hits;
    private final PaymentScreeningGateway payments;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public PageResult<ScreeningHit> hits(long organizationId, HitStatus status, PageQuery page) {
        return hits.search(organizationId, status, page);
    }

    @Override
    public ReviewResult review(Actor actor, long hitId, HitStatus decision, String note, RequestContext context) {
        if (decision != HitStatus.FALSE_POSITIVE && decision != HitStatus.CONFIRMED) {
            throw new DomainException("INVALID_DECISION", "Decision must be FALSE_POSITIVE or CONFIRMED");
        }
        if (note == null || note.isBlank()) {
            throw new DomainException("NOTE_REQUIRED", "A review note is required");
        }
        String trimmedNote = note.trim().length() > MAX_NOTE ? note.trim().substring(0, MAX_NOTE) : note.trim();
        long org = actor.organizationId();
        ScreeningHit hit = hits.find(org, hitId).orElseThrow(() -> new NotFoundException("Screening hit", hitId));
        Instant now = clock.instant();
        if (hit.status() != HitStatus.OPEN || !hits.decide(org, hitId, decision, actor.email(), trimmedNote, now)) {
            throw new ConflictException("HIT_ALREADY_REVIEWED", "This screening hit was already reviewed");
        }

        PaymentOutcome outcome = null;
        if (decision == HitStatus.CONFIRMED) {
            outcome = payments.confirmMatch(actor, hit.paymentReference(), context);
        } else if (hits.countUnresolved(org, hit.paymentReference()) == 0) {
            outcome = payments.clear(actor, hit.paymentReference(), context);
        }

        Map<String, String> details = new LinkedHashMap<>();
        details.put("hitId", String.valueOf(hitId));
        details.put("paymentReference", hit.paymentReference());
        details.put("listSource", hit.listSource().name());
        details.put("listRef", hit.listRef());
        details.put("decision", decision.name());
        if (outcome != null && outcome.paymentStatus() != null) {
            details.put("paymentStatus", outcome.paymentStatus());
        }
        auditTrail.record(new AuditEntry(org, actor.userId(), actor.email(), AuditAction.SCREENING_HIT_REVIEWED,
                "SCREENING_HIT", String.valueOf(hitId), AuditOutcome.SUCCESS, context.ipAddress(),
                context.userAgent(), details, now));

        ScreeningHit reviewed = hits.find(org, hitId).orElse(hit);
        if (outcome == null) {
            return new ReviewResult(reviewed, true, null, null,
                    "Other hits of this payment are still open; its screening status is unchanged");
        }
        return new ReviewResult(reviewed, outcome.found(), outcome.screeningStatus(), outcome.paymentStatus(),
                outcome.note());
    }
}
