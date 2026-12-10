package com.payops.aml.application.service;

import com.payops.aml.application.port.input.AmlMonitoringUseCase;
import com.payops.aml.application.port.output.AmlCaseRepository;
import com.payops.aml.application.port.output.AmlPaymentSource;
import com.payops.aml.application.port.output.AmlRuleRepository;
import com.payops.aml.application.port.output.AmlScanState;
import com.payops.aml.domain.AmlAlert;
import com.payops.aml.domain.AmlCase;
import com.payops.aml.domain.AmlCaseEvent;
import com.payops.aml.domain.AmlRuleConfig;
import com.payops.aml.domain.AmlRuleEngine;
import com.payops.aml.domain.AmlRuleType;
import com.payops.aml.domain.CustomerHistory;
import com.payops.aml.domain.MonitoredPayment;
import com.payops.aml.domain.RuleHit;
import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.payment.domain.PaymentScreeningStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.domain.Severity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Evaluates changed payments against each organisation's AML rules and groups the resulting
 * alerts into one active case per customer. Each payment is evaluated in its own transaction, so
 * one bad row cannot stall monitoring; the watermark advances per batch.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AmlMonitoringService implements AmlMonitoringUseCase {

    static final int BATCH_SIZE = 200;
    static final int MAX_BATCHES_PER_SCAN = 50;
    static final int MAX_HISTORY = 5_000;
    static final String SYSTEM_EMAIL = Actor.system(0).email();

    private final AmlPaymentSource payments;
    private final AmlRuleRepository rules;
    private final AmlCaseRepository cases;
    private final AmlScanState scanState;
    private final AuditTrail auditTrail;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public ScanResult scan(Instant eligibleUntil) {
        AmlScanState.Cursor cursor = scanState.load();
        int scanned = 0;
        int alerts = 0;
        int opened = 0;
        int failed = 0;
        Map<Long, Map<AmlRuleType, AmlRuleConfig>> ruleCache = new HashMap<>();
        for (int b = 0; b < MAX_BATCHES_PER_SCAN; b++) {
            List<MonitoredPayment> batch = payments.changedSince(cursor.at(), cursor.id(), eligibleUntil, BATCH_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            int batchAlerts = 0;
            for (MonitoredPayment payment : batch) {
                try {
                    Map<AmlRuleType, AmlRuleConfig> config = ruleCache.computeIfAbsent(payment.organizationId(),
                            this::effectiveRules);
                    Outcome outcome = transactions.execute(tx -> evaluate(payment, config));
                    if (outcome != null) {
                        batchAlerts += outcome.alerts();
                        opened += outcome.caseOpened() ? 1 : 0;
                    }
                } catch (RuntimeException e) {
                    failed++;
                    log.error("AML evaluation failed for payment {} (organisation {})", payment.reference(),
                            payment.organizationId(), e);
                }
            }
            scanned += batch.size();
            alerts += batchAlerts;
            MonitoredPayment last = batch.get(batch.size() - 1);
            cursor = new AmlScanState.Cursor(last.updatedAt(), last.id());
            scanState.advance(cursor, batch.size(), batchAlerts, clock.instant());
            if (batch.size() < BATCH_SIZE) {
                break;
            }
        }
        if (alerts > 0 || failed > 0) {
            log.info("AML scan: {} payments, {} alerts, {} cases opened, {} failed", scanned, alerts, opened, failed);
        }
        return new ScanResult(scanned, alerts, opened, failed);
    }

    /** The organisation's settings, defaults for rules it has not configured. */
    Map<AmlRuleType, AmlRuleConfig> effectiveRules(long organizationId) {
        Map<AmlRuleType, AmlRuleConfig> result = new EnumMap<>(AmlRuleType.class);
        for (AmlRuleType type : AmlRuleType.values()) {
            result.put(type, type.defaults());
        }
        rules.forOrganization(organizationId).forEach((type, stored) -> result.put(type, stored.config()));
        return result;
    }

    Outcome evaluate(MonitoredPayment p, Map<AmlRuleType, AmlRuleConfig> config) {
        long org = p.organizationId();
        Instant from = p.createdAt().minus(Duration.ofHours(AmlRuleEngine.lookbackHours(config)));
        List<MonitoredPayment> recent = from.equals(p.createdAt()) ? List.of()
                : payments.customerPayments(org, p.customerRef(), from, p.createdAt(), MAX_HISTORY);
        Instant previous = config.get(AmlRuleType.DORMANT_REACTIVATION).enabled()
                ? payments.previousActivity(org, p.customerRef(), p.createdAt(), p.id()).orElse(null) : null;
        boolean flagged = p.screeningStatus() == PaymentScreeningStatus.POTENTIAL_MATCH
                || p.screeningStatus() == PaymentScreeningStatus.CONFIRMED_MATCH;
        List<String> screeningHits = flagged && config.get(AmlRuleType.SANCTIONS_HIT).enabled()
                ? payments.screeningHits(org, p.reference()) : List.of();
        CustomerHistory history = new CustomerHistory(recent, previous,
                cases.priorAlerts(org, p.customerRef(), from), screeningHits);

        List<RuleHit> hits = AmlRuleEngine.evaluate(p, history, config);
        if (hits.isEmpty()) {
            return Outcome.NONE;
        }
        cases.lockCustomer(org, p.customerRef());
        hits = hits.stream().filter(h -> !cases.alertExists(org, p.reference(), h.rule().name())).toList();
        if (hits.isEmpty()) {
            return Outcome.NONE;
        }
        Instant now = clock.instant();
        Severity highest = hits.stream().map(RuleHit::severity).reduce((a, b) -> a.isAtLeast(b) ? a : b).orElseThrow();
        AmlCase amlCase = cases.findActive(org, p.customerRef()).orElse(null);
        boolean opened = false;
        if (amlCase == null) {
            amlCase = cases.insert(AmlCase.open(org, p.customerRef(), highest, now));
            opened = true;
            cases.insertEvent(new AmlCaseEvent(null, org, amlCase.id(), AmlCaseEvent.Type.CREATED, null,
                    amlCase.status(), "Opened by transaction monitoring", null, SYSTEM_EMAIL, now));
            audit(org, AuditAction.AML_CASE_CHANGED, "AML_CASE", amlCase.reference(), Map.of("change", "OPENED",
                    "customerRef", p.customerRef(), "severity", highest.name()), now);
        } else {
            AmlCase raised = amlCase.withAlertSeverity(highest);
            if (raised != amlCase) {
                cases.updateSeverity(raised);
                amlCase = raised;
            }
        }
        int stored = 0;
        for (RuleHit hit : hits) {
            AmlAlert alert = cases.insertAlert(AmlAlert.of(amlCase.id(), p, hit, now)).orElse(null);
            if (alert == null) {
                continue;
            }
            stored++;
            cases.insertEvent(new AmlCaseEvent(null, org, amlCase.id(), AmlCaseEvent.Type.ALERT_ADDED, null, null,
                    hit.rule().name() + " on " + p.reference() + ": " + alert.reason(), null, SYSTEM_EMAIL, now));
            audit(org, AuditAction.AML_ALERT_RAISED, "AML_ALERT", String.valueOf(alert.id()), Map.of(
                    "rule", hit.rule().name(), "severity", hit.severity().name(), "payment", p.reference(),
                    "case", amlCase.reference()), now);
        }
        return new Outcome(stored, opened);
    }

    private void audit(long org, AuditAction action, String resourceType, String resourceId,
                       Map<String, String> details, Instant now) {
        auditTrail.record(new AuditEntry(org, null, SYSTEM_EMAIL, action, resourceType, resourceId,
                AuditOutcome.SUCCESS, "internal", "payops360-aml-monitor", details, now));
    }

    record Outcome(int alerts, boolean caseOpened) {
        static final Outcome NONE = new Outcome(0, false);
    }
}
