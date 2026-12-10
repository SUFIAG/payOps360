package com.payops.routing.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.routing.application.port.input.PaymentRoutingUseCase;
import com.payops.routing.application.port.input.RoutingInsightUseCase;
import com.payops.routing.application.port.input.RoutingRuleUseCase;
import com.payops.routing.application.port.output.ProviderInsightsPort;
import com.payops.routing.application.port.output.RoutingDecisionRepository;
import com.payops.routing.application.port.output.RoutingRuleRepository;
import com.payops.routing.domain.CircuitBreaker;
import com.payops.routing.domain.CircuitState;
import com.payops.routing.domain.ProviderCandidate;
import com.payops.routing.domain.RoutingAttempt;
import com.payops.routing.domain.RoutingContext;
import com.payops.routing.domain.RoutingDecision;
import com.payops.routing.domain.RoutingEngine;
import com.payops.routing.domain.RoutingPlan;
import com.payops.routing.domain.RoutingRule;
import com.payops.routing.domain.RoutingStrategy;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional
public class RoutingService implements RoutingRuleUseCase, RoutingInsightUseCase, PaymentRoutingUseCase {

    static final int PRIORITY_STEP = 10;
    static final int DEFAULT_RULE_PRIORITY = 1_000_000;
    static final int MAX_RULES = 100;

    private final RoutingRuleRepository rules;
    private final RoutingDecisionRepository decisions;
    private final ProviderInsightsPort providers;
    private final AuditTrail auditTrail;
    private final RoutingSettings settings;
    private final Clock clock;
    private final RoutingEngine engine = new RoutingEngine();

    // ------------------------------------------------------------------ rules

    @Override
    @Transactional(readOnly = true)
    public List<RoutingRule> list(long organizationId) {
        return ordered(rules.findAll(organizationId));
    }

    @Override
    public RoutingRule create(Actor actor, RuleCommand command, RequestContext context) {
        List<RoutingRule> existing = rules.findAll(actor.organizationId());
        if (existing.size() >= MAX_RULES) {
            throw new DomainException("TOO_MANY_RULES", "An organisation may have at most " + MAX_RULES + " routing rules");
        }
        if (command.defaultRule()) {
            requireNoOtherDefault(existing, null);
        }
        int priority = command.defaultRule() ? DEFAULT_RULE_PRIORITY
                : existing.stream().filter(r -> !r.defaultRule()).mapToInt(RoutingRule::priority).max().orElse(0)
                + PRIORITY_STEP;
        RoutingRule rule = toRule(null, actor, command, priority, 0);
        RoutingRule saved = rules.insert(rule, actor.email());
        audit(actor, saved, "CREATED", context);
        return saved;
    }

    @Override
    public RoutingRule update(Actor actor, long id, RuleCommand command, RequestContext context) {
        List<RoutingRule> existing = rules.findAll(actor.organizationId());
        RoutingRule current = existing.stream().filter(r -> r.id() == id).findFirst()
                .orElseThrow(() -> new NotFoundException("RoutingRule", id));
        if (command.version() != null && command.version() != current.version()) {
            throw new ConflictException("STALE_ROUTING_RULE", "The rule was changed by someone else; reload and retry");
        }
        if (command.defaultRule() && !current.defaultRule()) {
            requireNoOtherDefault(existing, id);
        }
        int priority = command.defaultRule() ? DEFAULT_RULE_PRIORITY
                : current.defaultRule()
                ? existing.stream().filter(r -> !r.defaultRule()).mapToInt(RoutingRule::priority).max().orElse(0)
                + PRIORITY_STEP
                : current.priority();
        RoutingRule rule = toRule(id, actor, command, priority, current.version());
        RoutingRule saved = rules.update(rule, actor.email()).orElseThrow(() ->
                new ConflictException("STALE_ROUTING_RULE", "The rule was changed by someone else; reload and retry"));
        audit(actor, saved, "UPDATED", context);
        return saved;
    }

    @Override
    public void delete(Actor actor, long id, RequestContext context) {
        RoutingRule current = rules.find(actor.organizationId(), id)
                .orElseThrow(() -> new NotFoundException("RoutingRule", id));
        rules.delete(actor.organizationId(), id);
        audit(actor, current, "DELETED", context);
    }

    @Override
    public List<RoutingRule> reorder(Actor actor, List<Long> orderedIds, RequestContext context) {
        List<RoutingRule> existing = rules.findAll(actor.organizationId());
        Set<Long> movable = new HashSet<>();
        existing.stream().filter(r -> !r.defaultRule()).forEach(r -> movable.add(r.id()));
        if (orderedIds == null || orderedIds.size() != movable.size() || !movable.equals(new HashSet<>(orderedIds))) {
            throw new DomainException("INVALID_ORDER", "The new order must list every non-default rule exactly once");
        }
        Map<Long, Integer> priorities = new LinkedHashMap<>();
        for (int i = 0; i < orderedIds.size(); i++) {
            priorities.put(orderedIds.get(i), (i + 1) * PRIORITY_STEP);
        }
        rules.updatePriorities(actor.organizationId(), priorities, actor.email());
        auditTrail.record(new AuditEntry(actor.organizationId(), userId(actor), actor.email(),
                AuditAction.ROUTING_RULE_CHANGED, "ROUTING_RULE", null, AuditOutcome.SUCCESS, context.ipAddress(),
                context.userAgent(), Map.of("change", "REORDERED", "order", orderedIds.toString()), clock.instant()));
        return list(actor.organizationId());
    }

    // --------------------------------------------------------------- insights

    @Override
    @Transactional(readOnly = true)
    public Simulation simulate(long organizationId, RoutingContext payment, String simulatedFailureCode) {
        RoutingPlan plan = plan(organizationId, payment);
        if (plan.eligibleOrder().isEmpty()) {
            return new Simulation(null, plan, List.of());
        }
        List<RoutingAttempt> attempts = settings.failover().run(plan.eligibleOrder(),
                failures(simulatedFailureCode), clock.instant());
        return new Simulation(attempts.get(attempts.size() - 1).providerCode(), plan, attempts);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProviderRoutingStatus> providerStatus(long organizationId) {
        Instant now = clock.instant();
        return providers.providers(organizationId).stream()
                .sorted(Comparator.comparing(ProviderInsightsPort.ProviderInfo::code))
                .map(p -> new ProviderRoutingStatus(p.code(), p.name(), p.active(), p.health(), p.successRate(),
                        circuit(organizationId, p.code(), now)))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RoutingDecision> decisionFor(long organizationId, String paymentReference) {
        return decisions.findLatestByPayment(organizationId, paymentReference);
    }

    // ---------------------------------------------------------------- payments

    @Override
    public PaymentRoute route(long organizationId, RoutingContext payment, String reportedFailureCode) {
        RoutingPlan plan = plan(organizationId, payment);
        Instant now = clock.instant();
        List<RoutingAttempt> attempts = settings.failover().run(plan.eligibleOrder(), failures(reportedFailureCode), now);
        RoutingDecision decision = RoutingDecision.of(organizationId, plan, attempts, now);
        long id = decisions.save(decision);
        return new PaymentRoute(id, decision.chosenProvider(), decision.failedOver(), decision.ruleName());
    }

    @Override
    public void attach(Actor actor, long decisionId, String paymentReference, RequestContext context) {
        decisions.attachPayment(actor.organizationId(), decisionId, paymentReference);
        RoutingDecision decision = decisions.findLatestByPayment(actor.organizationId(), paymentReference).orElse(null);
        Map<String, String> details = new LinkedHashMap<>();
        if (decision != null) {
            details.put("provider", decision.chosenProvider());
            details.put("rule", decision.ruleName());
            details.put("strategy", decision.strategy().name());
            details.put("failedOver", String.valueOf(decision.failedOver()));
            details.put("attempts", String.valueOf(decision.attempts().size()));
        }
        auditTrail.record(new AuditEntry(actor.organizationId(), userId(actor), actor.email(),
                AuditAction.PAYMENT_ROUTED, "PAYMENT", paymentReference, AuditOutcome.SUCCESS,
                context == null ? null : context.ipAddress(), context == null ? null : context.userAgent(), details,
                clock.instant()));
    }

    // ------------------------------------------------------------------------

    private RoutingPlan plan(long organizationId, RoutingContext payment) {
        List<RoutingRule> all = rules.findAll(organizationId);
        boolean needsFees = all.stream().anyMatch(r -> r.enabled() && r.strategy() == RoutingStrategy.LOWEST_COST);
        Instant now = clock.instant();
        Map<String, ProviderCandidate> candidates = new LinkedHashMap<>();
        for (ProviderInsightsPort.ProviderInfo p : providers.providers(organizationId)) {
            BigDecimal fee = needsFees && p.active() && payment.amount() != null
                    ? providers.expectedFee(organizationId, p.code(), payment.method(), payment.currency(),
                    payment.amount()).orElse(null)
                    : null;
            CircuitState circuit = p.active() ? circuit(organizationId, p.code(), now) : CircuitState.CLOSED;
            candidates.put(p.code().toLowerCase(Locale.ROOT),
                    new ProviderCandidate(p.code(), p.active(), p.health(), p.successRate(), fee, circuit));
        }
        return engine.plan(all, payment, candidates);
    }

    private CircuitState circuit(long organizationId, String providerCode, Instant now) {
        var policy = settings.circuitBreaker();
        List<CircuitBreaker.Outcome> outcomes = providers.recentOutcomes(organizationId, providerCode,
                        now.minus(policy.window()), settings.outcomeSample()).stream()
                // A decline (card refused, insufficient funds) proves the provider is up.
                .map(o -> new CircuitBreaker.Outcome(o.at(), !o.failed() || !settings.failover().isRetryable(o.failureCode())))
                .toList();
        return CircuitBreaker.evaluate(outcomes, policy, now);
    }

    private static List<String> failures(String firstFailure) {
        List<String> list = new ArrayList<>();
        if (firstFailure != null && !firstFailure.isBlank()) {
            list.add(firstFailure.trim());
        }
        return list;
    }

    private static RoutingRule toRule(Long id, Actor actor, RuleCommand c, int priority, long version) {
        return new RoutingRule(id, actor.organizationId(), c.name(), priority, c.enabled(), c.defaultRule(),
                c.conditions(), c.strategy(), c.targets(), actor.email(), null, version);
    }

    private static void requireNoOtherDefault(List<RoutingRule> existing, Long except) {
        if (existing.stream().anyMatch(r -> r.defaultRule() && !r.id().equals(except))) {
            throw new ConflictException("DEFAULT_RULE_EXISTS", "This organisation already has a default routing rule");
        }
    }

    static List<RoutingRule> ordered(List<RoutingRule> all) {
        return all.stream().sorted(Comparator.comparing(RoutingRule::defaultRule)
                .thenComparingInt(RoutingRule::priority)
                .thenComparing(r -> r.id() == null ? Long.MAX_VALUE : r.id())).toList();
    }

    private void audit(Actor actor, RoutingRule rule, String change, RequestContext context) {
        auditTrail.record(new AuditEntry(actor.organizationId(), userId(actor), actor.email(),
                AuditAction.ROUTING_RULE_CHANGED, "ROUTING_RULE", String.valueOf(rule.id()), AuditOutcome.SUCCESS,
                context.ipAddress(), context.userAgent(),
                Map.of("change", change, "name", rule.name(), "strategy", rule.strategy().name(),
                        "targets", String.join(",", rule.targets().stream().map(t -> t.providerCode()).toList()),
                        "enabled", String.valueOf(rule.enabled())),
                clock.instant()));
    }

    private static Long userId(Actor actor) {
        return actor.isSystem() ? null : actor.userId();
    }
}
