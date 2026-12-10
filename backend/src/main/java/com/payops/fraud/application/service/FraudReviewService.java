package com.payops.fraud.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.fraud.application.port.input.FraudReviewUseCase;
import com.payops.fraud.application.port.output.FraudCaseRepository;
import com.payops.fraud.application.port.output.PaymentHoldGateway;
import com.payops.fraud.application.port.output.PaymentHoldGateway.HoldOutcome;
import com.payops.fraud.domain.CaseStatus;
import com.payops.fraud.domain.FraudCase;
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
public class FraudReviewService implements FraudReviewUseCase {

    private static final int MAX_NOTE = 1000;

    private final FraudCaseRepository cases;
    private final PaymentHoldGateway payments;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public PageResult<FraudCase> cases(long organizationId, CaseFilter filter, PageQuery page) {
        return cases.search(organizationId, filter == null ? new CaseFilter(null, null, null, null) : filter, page);
    }

    @Override
    public ReviewResult review(Actor actor, long caseId, boolean approve, String note, RequestContext context) {
        if (note == null || note.isBlank()) {
            throw new DomainException("NOTE_REQUIRED", "A review note is required");
        }
        String trimmed = note.trim().length() > MAX_NOTE ? note.trim().substring(0, MAX_NOTE) : note.trim();
        long org = actor.organizationId();
        FraudCase fraudCase = cases.find(org, caseId).orElseThrow(() -> new NotFoundException("Fraud case", caseId));
        if (fraudCase.status() == CaseStatus.BLOCKED || fraudCase.status() == CaseStatus.SHADOW) {
            throw new DomainException("CASE_NOT_REVIEWABLE", "Only cases held for review can be approved or declined");
        }
        Instant now = clock.instant();
        CaseStatus decision = approve ? CaseStatus.APPROVED : CaseStatus.DECLINED;
        if (fraudCase.status() != CaseStatus.PENDING
                || !cases.decide(org, caseId, decision, actor.email(), trimmed, now)) {
            throw new ConflictException("CASE_ALREADY_REVIEWED", "This fraud case was already reviewed");
        }
        HoldOutcome outcome = payments.resolve(actor, fraudCase.paymentReference(), approve, trimmed, context);

        Map<String, String> details = new LinkedHashMap<>();
        details.put("caseId", String.valueOf(caseId));
        details.put("paymentReference", fraudCase.paymentReference());
        details.put("decision", decision.name());
        details.put("score", String.valueOf(fraudCase.score()));
        if (outcome.paymentStatus() != null) {
            details.put("paymentStatus", outcome.paymentStatus());
        }
        auditTrail.record(new AuditEntry(org, actor.userId(), actor.email(), AuditAction.FRAUD_REVIEWED,
                "FRAUD_CASE", String.valueOf(caseId), AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(),
                details, now));
        FraudCase reviewed = cases.find(org, caseId).orElse(fraudCase);
        return new ReviewResult(reviewed, outcome.found(), outcome.paymentStatus(), outcome.note());
    }
}
