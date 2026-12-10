package com.payops.routing.application;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.routing.application.port.input.PaymentRoutingUseCase.PaymentRoute;
import com.payops.routing.application.port.input.RoutingInsightUseCase.Simulation;
import com.payops.routing.application.port.input.RoutingRuleUseCase.RuleCommand;
import com.payops.routing.application.port.output.ProviderInsightsPort;
import com.payops.routing.application.port.output.ProviderInsightsPort.Outcome;
import com.payops.routing.application.port.output.ProviderInsightsPort.ProviderInfo;
import com.payops.routing.application.port.output.RoutingDecisionRepository;
import com.payops.routing.application.port.output.RoutingRuleRepository;
import com.payops.routing.application.service.RoutingService;
import com.payops.routing.application.service.RoutingSettings;
import com.payops.routing.domain.AttemptOutcome;
import com.payops.routing.domain.CandidateVerdict;
import com.payops.routing.domain.CircuitBreakerPolicy;
import com.payops.routing.domain.CircuitState;
import com.payops.routing.domain.FailoverPolicy;
import com.payops.routing.domain.ProviderHealth;
import com.payops.routing.domain.RoutingConditions;
import com.payops.routing.domain.RoutingContext;
import com.payops.routing.domain.RoutingDecision;
import com.payops.routing.domain.RoutingRule;
import com.payops.routing.domain.RoutingStrategy;
import com.payops.routing.domain.RoutingTarget;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoutingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
    private static final Actor ACTOR = new Actor(3, 1, "ops@acme.test", "ADMIN");
    private static final RequestContext CONTEXT = new RequestContext("10.0.0.1", "test");

    private final RoutingRuleRepository rules = mock(RoutingRuleRepository.class);
    private final RoutingDecisionRepository decisions = mock(RoutingDecisionRepository.class);
    private final ProviderInsightsPort providers = mock(ProviderInsightsPort.class);
    private final AuditTrail audit = mock(AuditTrail.class);
    private final RoutingService service = new RoutingService(rules, decisions, providers, audit,
            new RoutingSettings(new FailoverPolicy(3, Set.of("PROCESSOR_TIMEOUT")),
                    new CircuitBreakerPolicy(3, Duration.ofMinutes(10), Duration.ofSeconds(60)), 50),
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final List<RoutingRule> stored = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(rules.findAll(1)).thenReturn(stored);
        when(providers.providers(1)).thenReturn(List.of(
                new ProviderInfo("stripe", "Stripe", true, ProviderHealth.HEALTHY, new BigDecimal("98.0")),
                new ProviderInfo("checkout", "Checkout", true, ProviderHealth.HEALTHY, new BigDecimal("99.0")),
                new ProviderInfo("hyperpay", "HyperPay", true, ProviderHealth.HEALTHY, new BigDecimal("95.0"))));
        when(providers.recentOutcomes(anyLong(), anyString(), any(), anyInt())).thenReturn(List.of());
        when(rules.insert(any(), anyString())).thenAnswer(inv -> {
            RoutingRule r = inv.getArgument(0);
            return new RoutingRule(100L + stored.size(), r.organizationId(), r.name(), r.priority(), r.enabled(),
                    r.defaultRule(), r.conditions(), r.strategy(), r.targets(), r.updatedBy(), NOW, 0);
        });
        when(decisions.save(any())).thenReturn(900L);
    }

    private static RuleCommand command(String name, boolean isDefault, RoutingStrategy strategy, String... codes) {
        return new RuleCommand(name, true, isDefault, RoutingConditions.none(), strategy,
                java.util.Arrays.stream(codes).map(c -> new RoutingTarget(c, 0)).toList(), null);
    }

    private static RoutingRule stored(long id, String name, int priority, boolean isDefault, RoutingStrategy s,
                                      RoutingConditions conditions, String... codes) {
        return new RoutingRule(id, 1, name, priority, true, isDefault, conditions, s,
                java.util.Arrays.stream(codes).map(c -> new RoutingTarget(c, 0)).toList(), "x", NOW, 2);
    }

    private static RoutingContext sar(String customer) {
        return new RoutingContext(new BigDecimal("100"), "SAR", "CARD", "SA", customer, "key-" + customer);
    }

    // ------------------------------------------------------------------ rules

    @Test
    void createAppendsAfterExistingRulesAndAudits() {
        stored.add(stored(1, "A", 10, false, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe"));
        stored.add(stored(2, "B", 30, false, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe"));
        RoutingRule created = service.create(ACTOR, command("C", false, RoutingStrategy.PRIORITY, "checkout"), CONTEXT);
        assertThat(created.priority()).isEqualTo(40);
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().action()).isEqualTo(AuditAction.ROUTING_RULE_CHANGED);
        assertThat(entry.getValue().details()).containsEntry("change", "CREATED");
    }

    @Test
    void onlyOneDefaultRule() {
        stored.add(stored(1, "Default", 1_000_000, true, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe"));
        assertThatThrownBy(() -> service.create(ACTOR, command("Another", true, RoutingStrategy.PRIORITY, "stripe"), CONTEXT))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void staleVersionIsRejected() {
        stored.add(stored(1, "A", 10, false, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe"));
        RuleCommand stale = new RuleCommand("A", true, false, RoutingConditions.none(), RoutingStrategy.PRIORITY,
                List.of(new RoutingTarget("stripe", 0)), 1L);
        assertThatThrownBy(() -> service.update(ACTOR, 1, stale, CONTEXT)).isInstanceOf(ConflictException.class);
    }

    @Test
    void reorderMustNameEveryRuleAndRenumbersPriorities() {
        stored.add(stored(1, "A", 10, false, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe"));
        stored.add(stored(2, "B", 20, false, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe"));
        stored.add(stored(3, "Default", 1_000_000, true, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe"));
        assertThatThrownBy(() -> service.reorder(ACTOR, List.of(1L), CONTEXT)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.reorder(ACTOR, List.of(1L, 3L), CONTEXT)).isInstanceOf(DomainException.class);

        service.reorder(ACTOR, List.of(2L, 1L), CONTEXT);
        verify(rules).updatePriorities(1, Map.of(2L, 10, 1L, 20), ACTOR.email());
    }

    // ---------------------------------------------------------------- routing

    @Test
    void routePicksByStrategyAndStoresTheDecision() {
        stored.add(stored(1, "Best", 10, false, RoutingStrategy.HIGHEST_SUCCESS_RATE, RoutingConditions.none(),
                "stripe", "checkout", "hyperpay"));
        PaymentRoute route = service.route(1, sar("C1"), null);
        assertThat(route.providerCode()).isEqualTo("checkout");
        assertThat(route.decisionId()).isEqualTo(900L);
        assertThat(route.failedOver()).isFalse();
        ArgumentCaptor<RoutingDecision> saved = ArgumentCaptor.forClass(RoutingDecision.class);
        verify(decisions).save(saved.capture());
        assertThat(saved.getValue().ruleId()).isEqualTo(1L);
        assertThat(saved.getValue().candidates()).hasSize(3);
        assertThat(saved.getValue().attempts()).hasSize(1);
    }

    @Test
    void retryableFailureFailsOverAndIsRecordedAsAnAttempt() {
        stored.add(stored(1, "Prio", 10, false, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe", "checkout"));
        PaymentRoute route = service.route(1, sar("C2"), "PROCESSOR_TIMEOUT");
        assertThat(route.providerCode()).isEqualTo("checkout");
        assertThat(route.failedOver()).isTrue();
        ArgumentCaptor<RoutingDecision> saved = ArgumentCaptor.forClass(RoutingDecision.class);
        verify(decisions).save(saved.capture());
        assertThat(saved.getValue().attempts()).extracting(a -> a.outcome())
                .containsExactly(AttemptOutcome.FAILED, AttemptOutcome.ROUTED);
    }

    @Test
    void openCircuitSkipsTheProvider() {
        stored.add(stored(1, "Prio", 10, false, RoutingStrategy.PRIORITY, RoutingConditions.none(), "stripe", "checkout"));
        when(providers.recentOutcomes(eq(1L), eq("stripe"), any(), anyInt())).thenReturn(List.of(
                new Outcome(NOW.minusSeconds(5), true, "PROCESSOR_TIMEOUT"),
                new Outcome(NOW.minusSeconds(10), true, "PROCESSOR_TIMEOUT"),
                new Outcome(NOW.minusSeconds(15), true, "PROCESSOR_TIMEOUT")));
        Simulation simulation = service.simulate(1, sar("C3"), null);
        assertThat(simulation.chosenProvider()).isEqualTo("checkout");
        assertThat(simulation.plan().candidates().get(0).verdict()).isEqualTo(CandidateVerdict.CIRCUIT_OPEN);
        verify(decisions, never()).save(any());
    }

    @Test
    void declinesDoNotTripTheCircuit() {
        when(providers.recentOutcomes(eq(1L), eq("stripe"), any(), anyInt())).thenReturn(List.of(
                new Outcome(NOW.minusSeconds(5), true, "INSUFFICIENT_FUNDS"),
                new Outcome(NOW.minusSeconds(10), true, "DO_NOT_HONOR"),
                new Outcome(NOW.minusSeconds(15), true, "INSUFFICIENT_FUNDS")));
        assertThat(service.providerStatus(1)).filteredOn(p -> p.code().equals("stripe"))
                .extracting(p -> p.circuit()).containsExactly(CircuitState.CLOSED);
    }

    @Test
    void lowestCostUsesFeeEstimates() {
        stored.add(stored(1, "Cheap", 10, false, RoutingStrategy.LOWEST_COST, RoutingConditions.none(),
                "stripe", "checkout", "hyperpay"));
        when(providers.expectedFee(eq(1L), anyString(), any(), any(), any())).thenReturn(Optional.empty());
        when(providers.expectedFee(1L, "hyperpay", "CARD", "SAR", new BigDecimal("100")))
                .thenReturn(Optional.of(new BigDecimal("1.20")));
        when(providers.expectedFee(1L, "stripe", "CARD", "SAR", new BigDecimal("100")))
                .thenReturn(Optional.of(new BigDecimal("2.90")));
        assertThat(service.simulate(1, sar("C4"), null).plan().eligibleOrder())
                .containsExactly("hyperpay", "stripe", "checkout");
    }

    @Test
    void noEligibleProviderRaisesNoRoute() {
        stored.add(stored(1, "Ghost", 10, false, RoutingStrategy.PRIORITY, RoutingConditions.none(), "ghost"));
        assertThatThrownBy(() -> service.route(1, sar("C5"), null)).isInstanceOf(DomainException.class)
                .hasMessageContaining("No healthy provider");
        assertThat(service.simulate(1, sar("C5"), null).chosenProvider()).isNull();
    }

    @Test
    void attachLinksThePaymentAndAuditsPaymentRouted() {
        service.attach(ACTOR, 900L, "PAY-1", CONTEXT);
        verify(decisions).attachPayment(1, 900L, "PAY-1");
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().action()).isEqualTo(AuditAction.PAYMENT_ROUTED);
        assertThat(entry.getValue().resourceId()).isEqualTo("PAY-1");
    }

    @Test
    void reorderAuditsOnce() {
        service.reorder(ACTOR, List.of(), CONTEXT);
        verify(rules).updatePriorities(eq(1L), anyMap(), eq(ACTOR.email()));
        verify(audit).record(any());
    }
}
