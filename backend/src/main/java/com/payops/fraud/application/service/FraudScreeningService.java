package com.payops.fraud.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.fraud.application.port.input.FraudScreeningUseCase;
import com.payops.fraud.application.port.output.FraudCaseRepository;
import com.payops.fraud.application.port.output.FraudListRepository;
import com.payops.fraud.application.port.output.FraudRuleSetRepository;
import com.payops.fraud.application.port.output.PaymentHistoryReader;
import com.payops.fraud.application.port.output.TenantTimeZone;
import com.payops.fraud.domain.CaseStatus;
import com.payops.fraud.domain.FraudCase;
import com.payops.fraud.domain.FraudDecision;
import com.payops.fraud.domain.FraudEngine;
import com.payops.fraud.domain.FraudEvaluation;
import com.payops.fraud.domain.FraudListEntry;
import com.payops.fraud.domain.FraudRuleSet;
import com.payops.fraud.domain.FraudRuleType;
import com.payops.fraud.domain.FraudSubject;
import com.payops.fraud.domain.PaymentHistory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Evaluates payments in-process at ingestion: two indexed lookups (rule set, lists) plus one
 * indexed velocity query per distinct window of the enabled velocity rules.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class FraudScreeningService implements FraudScreeningUseCase {

    private final FraudRuleSetRepository ruleSets;
    private final FraudListRepository lists;
    private final FraudCaseRepository cases;
    private final PaymentHistoryReader payments;
    private final TenantTimeZone zones;
    private final AuditTrail auditTrail;

    @Override
    public Verdict screen(Request r) {
        long started = System.nanoTime();
        try {
            long org = r.organizationId();
            FraudRuleSet ruleSet = ruleSets.latest(org).orElseGet(() -> FraudRuleSet.none(org));
            List<FraudListEntry> entries = lists.active(org, r.at());
            Integer version = ruleSet.isPublished() ? ruleSet.version() : null;
            if (ruleSet.rules().stream().noneMatch(rule -> rule.enabled()) && entries.isEmpty()) {
                return new Verdict(FraudDecision.ALLOW.name(), 0, version, List.of());
            }
            boolean needsHour = ruleSet.rules().stream()
                    .anyMatch(rule -> rule.enabled() && rule.type() == FraudRuleType.UNUSUAL_HOUR);
            int hour = r.at().atZone(needsHour ? zones.of(org) : ZoneOffset.UTC).getHour();
            FraudSubject subject = new FraudSubject(r.customerRef(), r.amount(), r.currency(), r.country(),
                    r.cardBin(), FraudSubject.domainOf(r.customerEmail()), r.modelScore(), hour);
            FraudEvaluation evaluation = FraudEngine.evaluate(ruleSet, entries, subject,
                    new LiveHistory(payments, org, subject.customerRef(), subject.currency(), r.at()), r.at());
            record(r, evaluation);
            log.debug("Fraud evaluation of {}: {} score {} in {} us", r.paymentReference(), evaluation.decision(),
                    evaluation.score(), (System.nanoTime() - started) / 1000);
            return new Verdict(evaluation.decision().name(), evaluation.score(), evaluation.ruleSetVersion(),
                    evaluation.reasonSummaries());
        } catch (RuntimeException e) {
            log.error("Fraud evaluation of payment {} failed; allowing it", r.paymentReference(), e);
            return new Verdict(FraudDecision.ALLOW.name(), 0, null, List.of("Fraud evaluation unavailable"));
        }
    }

    private void record(Request r, FraudEvaluation evaluation) {
        FraudDecision decision = evaluation.decision();
        if (decision == FraudDecision.ALLOW && !evaluation.shadowEscalates()) {
            return;
        }
        CaseStatus status;
        FraudDecision recorded;
        int score;
        if (decision == FraudDecision.ALLOW) {
            // Shadow rules alone would have escalated: record it for tuning, enforce nothing.
            status = CaseStatus.SHADOW;
            recorded = evaluation.shadowDecision();
            score = evaluation.score() + evaluation.shadowScore();
            log.info("Shadow fraud rules would have raised {} on payment {} (score {})", recorded,
                    r.paymentReference(), score);
        } else {
            status = decision == FraudDecision.BLOCK ? CaseStatus.BLOCKED : CaseStatus.PENDING;
            recorded = decision;
            score = evaluation.score();
        }
        FraudCase saved = cases.insert(new FraudCase(null, r.organizationId(), r.paymentReference(), recorded, status,
                score, evaluation.ruleSetVersion(), evaluation.reasonSummaries(), r.amount(),
                r.currency().toUpperCase(java.util.Locale.ROOT), r.customerRef(), r.country(), null, null, null, r.at()));
        if (status == CaseStatus.SHADOW) {
            return;
        }
        Map<String, String> details = new LinkedHashMap<>();
        details.put("decision", decision.name());
        details.put("score", String.valueOf(evaluation.score()));
        details.put("caseId", String.valueOf(saved.id()));
        details.put("ruleSetVersion", String.valueOf(evaluation.ruleSetVersion()));
        details.put("reasons", String.join("; ", evaluation.reasonSummaries()));
        auditTrail.record(new AuditEntry(r.organizationId(), r.actorUserId() == 0 ? null : r.actorUserId(),
                r.actorEmail(), AuditAction.FRAUD_DECISION, "PAYMENT", r.paymentReference(), AuditOutcome.SUCCESS,
                null, null, details, r.at()));
    }

    /** Velocity answers from indexed queries, one per distinct window, cached for this evaluation. */
    static final class LiveHistory implements PaymentHistory {

        private final PaymentHistoryReader reader;
        private final long organizationId;
        private final String customerRef;
        private final String currency;
        private final Instant at;
        private final Map<Duration, PaymentHistoryReader.Velocity> windows = new HashMap<>();
        private Boolean newCustomer;

        LiveHistory(PaymentHistoryReader reader, long organizationId, String customerRef, String currency,
                    Instant at) {
            this.reader = reader;
            this.organizationId = organizationId;
            this.customerRef = customerRef;
            this.currency = currency;
            this.at = at;
        }

        private PaymentHistoryReader.Velocity window(Duration window) {
            return windows.computeIfAbsent(window,
                    w -> reader.velocity(organizationId, customerRef, currency, at.minus(w), at));
        }

        @Override
        public long countWithin(Duration window) {
            return window(window).count();
        }

        @Override
        public BigDecimal amountWithin(Duration window) {
            return window(window).amount();
        }

        @Override
        public boolean isNewCustomer() {
            if (newCustomer == null) {
                newCustomer = !reader.hasPaymentsBefore(organizationId, customerRef, at);
            }
            return newCustomer;
        }
    }
}
