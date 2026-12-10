package com.payops.fraud.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.fraud.application.port.input.FraudRulesUseCase;
import com.payops.fraud.application.port.output.FraudListRepository;
import com.payops.fraud.application.port.output.FraudRuleSetRepository;
import com.payops.fraud.application.port.output.PaymentHistoryReader;
import com.payops.fraud.application.port.output.PaymentHistoryReader.HistoricalPayment;
import com.payops.fraud.application.port.output.TenantTimeZone;
import com.payops.fraud.domain.FraudDecision;
import com.payops.fraud.domain.FraudEngine;
import com.payops.fraud.domain.FraudEvaluation;
import com.payops.fraud.domain.FraudListEntry;
import com.payops.fraud.domain.FraudReason;
import com.payops.fraud.domain.FraudRule;
import com.payops.fraud.domain.FraudRuleSet;
import com.payops.fraud.domain.FraudSubject;
import com.payops.fraud.domain.PaymentHistory;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
@Transactional
public class FraudRulesService implements FraudRulesUseCase {

    static final int MAX_BACKTEST_ROWS = 100_000;
    static final int SAMPLES = 20;

    private final FraudRuleSetRepository ruleSets;
    private final FraudListRepository lists;
    private final PaymentHistoryReader payments;
    private final TenantTimeZone zones;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public FraudRuleSet current(long organizationId) {
        return ruleSets.latest(organizationId).orElseGet(() -> FraudRuleSet.none(organizationId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<FraudRuleSet> history(long organizationId, int limit) {
        return ruleSets.history(organizationId, Math.max(1, Math.min(limit, 100)));
    }

    @Override
    public FraudRuleSet publish(Actor actor, Draft draft, RequestContext context) {
        long org = actor.organizationId();
        if (draft.note() != null && draft.note().length() > 500) {
            throw new DomainException("INVALID_RULE", "The note is limited to 500 characters");
        }
        Instant now = clock.instant();
        int next = current(org).version() + 1;
        FraudRuleSet saved = ruleSets.insert(new FraudRuleSet(org, next, draft.rules(), draft.thresholds(),
                draft.note(), actor.email(), now));
        Map<String, String> details = new LinkedHashMap<>();
        details.put("change", "RULE_SET_PUBLISHED");
        details.put("version", String.valueOf(saved.version()));
        details.put("rules", String.valueOf(saved.rules().size()));
        details.put("reviewAt", String.valueOf(saved.thresholds().reviewAt()));
        details.put("blockAt", String.valueOf(saved.thresholds().blockAt()));
        if (saved.note() != null) {
            details.put("note", saved.note());
        }
        audit(actor, "FRAUD_RULE_SET", String.valueOf(saved.version()), details, context, now);
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public List<FraudListEntry> listEntries(long organizationId) {
        return lists.all(organizationId);
    }

    @Override
    public FraudListEntry addListEntry(Actor actor, NewListEntry entry, RequestContext context) {
        Instant now = clock.instant();
        if (entry.expiresAt() != null && !entry.expiresAt().isAfter(now)) {
            throw new DomainException("INVALID_LIST_ENTRY", "The expiry must be in the future");
        }
        if (entry.note() != null && entry.note().length() > 500) {
            throw new DomainException("INVALID_LIST_ENTRY", "The note is limited to 500 characters");
        }
        FraudListEntry saved = lists.insert(new FraudListEntry(null, actor.organizationId(), entry.listType(),
                entry.kind(), entry.value(), entry.note(), entry.expiresAt(), actor.email(), now));
        Map<String, String> details = new LinkedHashMap<>();
        details.put("change", "LIST_ENTRY_ADDED");
        details.put("listType", saved.listType().name());
        details.put("kind", saved.kind().name());
        details.put("value", saved.value());
        details.put("expiresAt", String.valueOf(saved.expiresAt()));
        audit(actor, "FRAUD_LIST_ENTRY", String.valueOf(saved.id()), details, context, now);
        return saved;
    }

    @Override
    public void removeListEntry(Actor actor, long id, RequestContext context) {
        FraudListEntry entry = lists.find(actor.organizationId(), id)
                .orElseThrow(() -> new NotFoundException("Fraud list entry", id));
        if (!lists.delete(actor.organizationId(), id)) {
            throw new NotFoundException("Fraud list entry", id);
        }
        Map<String, String> details = new LinkedHashMap<>();
        details.put("change", "LIST_ENTRY_REMOVED");
        details.put("listType", entry.listType().name());
        details.put("kind", entry.kind().name());
        details.put("value", entry.value());
        audit(actor, "FRAUD_LIST_ENTRY", String.valueOf(id), details, context, clock.instant());
    }

    // ------------------------------------------------------------------ backtest

    @Override
    @Transactional(readOnly = true)
    public BacktestResult backtest(Actor actor, Draft draft, int days) {
        if (days < 1 || days > MAX_BACKTEST_DAYS) {
            throw new DomainException("INVALID_BACKTEST", "Days must be between 1 and " + MAX_BACKTEST_DAYS);
        }
        long org = actor.organizationId();
        FraudRuleSet candidate = new FraudRuleSet(org, 0, draft.rules(), draft.thresholds(), draft.note(),
                actor.email(), null);
        FraudRuleSet inForce = current(org);
        Instant to = clock.instant();
        Instant from = to.minus(Duration.ofDays(days));
        // Velocity needs the payments just before the backtest window; new-customer detection
        // looks back at least a day further (an approximation: older history is not loaded).
        long preloadMinutes = Math.max(24 * 60, Stream.concat(candidate.rules().stream(), inForce.rules().stream())
                .filter(r -> r.windowMinutes() != null).mapToLong(FraudRule::windowMinutes).max().orElse(0));
        Instant loadFrom = from.minus(Duration.ofMinutes(preloadMinutes));
        List<FraudListEntry> entries = lists.active(org, to);
        ZoneId zone = zones.of(org);

        Map<String, List<HistoricalPayment>> byCustomer = new HashMap<>();
        int[] counts = new int[7]; // evaluated, draft allow/review/block, current allow/review/block
        int[] rows = {0};
        Map<String, Integer> ruleHits = new TreeMap<>();
        PriorityQueue<Sample> top = new PriorityQueue<>(Comparator.comparingInt(Sample::score));

        payments.forEachCreated(org, loadFrom, to, MAX_BACKTEST_ROWS, p -> {
            rows[0]++;
            List<HistoricalPayment> earlier = byCustomer.computeIfAbsent(p.customerRef(), k -> new ArrayList<>());
            if (!p.createdAt().isBefore(from)) {
                FraudSubject subject = new FraudSubject(p.customerRef(), p.amount(), p.currency(), p.country(), null,
                        null, p.riskScore(), p.createdAt().atZone(zone).getHour());
                PaymentHistory history = new InMemoryHistory(earlier, p);
                FraudEvaluation d = FraudEngine.evaluate(candidate, entries, subject, history, p.createdAt());
                FraudEvaluation c = FraudEngine.evaluate(inForce, entries, subject, history, p.createdAt());
                counts[0]++;
                counts[1 + d.decision().ordinal()]++;
                counts[4 + c.decision().ordinal()]++;
                for (FraudReason reason : d.reasons()) {
                    ruleHits.merge(reason.rule(), 1, Integer::sum);
                }
                if (d.decision() != FraudDecision.ALLOW) {
                    top.add(new Sample(p.reference(), p.createdAt(), p.customerRef(), p.amount(), p.currency(),
                            d.decision(), d.score(), d.reasonSummaries()));
                    if (top.size() > SAMPLES) {
                        top.poll();
                    }
                }
            }
            earlier.add(p);
        });

        List<Sample> samples = new ArrayList<>(top);
        samples.sort(Comparator.comparingInt(Sample::score).reversed().thenComparing(Sample::createdAt));
        return new BacktestResult(days, from, to, counts[0], new Counts(counts[1], counts[2], counts[3]),
                new Counts(counts[4], counts[5], counts[6]), ruleHits, samples, rows[0] >= MAX_BACKTEST_ROWS);
    }

    /** History from the payments already streamed (oldest first) for one customer. */
    static final class InMemoryHistory implements PaymentHistory {

        private final List<HistoricalPayment> earlier;
        private final HistoricalPayment current;

        InMemoryHistory(List<HistoricalPayment> earlier, HistoricalPayment current) {
            this.earlier = earlier;
            this.current = current;
        }

        @Override
        public long countWithin(Duration window) {
            Instant since = current.createdAt().minus(window);
            long n = 0;
            for (int i = earlier.size() - 1; i >= 0 && !earlier.get(i).createdAt().isBefore(since); i--) {
                n++;
            }
            return n;
        }

        @Override
        public BigDecimal amountWithin(Duration window) {
            Instant since = current.createdAt().minus(window);
            BigDecimal sum = BigDecimal.ZERO;
            for (int i = earlier.size() - 1; i >= 0 && !earlier.get(i).createdAt().isBefore(since); i--) {
                if (earlier.get(i).currency().equalsIgnoreCase(current.currency())) {
                    sum = sum.add(earlier.get(i).amount());
                }
            }
            return sum;
        }

        @Override
        public boolean isNewCustomer() {
            return earlier.isEmpty();
        }
    }

    private void audit(Actor actor, String resourceType, String resourceId, Map<String, String> details,
                       RequestContext context, Instant at) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.FRAUD_RULE_CHANGED, resourceType, resourceId, AuditOutcome.SUCCESS, context.ipAddress(),
                context.userAgent(), details, at));
    }
}
