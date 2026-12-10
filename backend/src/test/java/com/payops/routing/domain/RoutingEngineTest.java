package com.payops.routing.domain;

import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoutingEngineTest {

    private final RoutingEngine engine = new RoutingEngine();

    private static RoutingContext payment(String amount, String currency, String method, String country,
                                          String customer) {
        return new RoutingContext(new BigDecimal(amount), currency, method, country, customer, "KEY-" + customer);
    }

    private static ProviderCandidate healthy(String code) {
        return new ProviderCandidate(code, true, ProviderHealth.HEALTHY, null, null, CircuitState.CLOSED);
    }

    private static Map<String, ProviderCandidate> providers(ProviderCandidate... candidates) {
        Map<String, ProviderCandidate> map = new LinkedHashMap<>();
        for (ProviderCandidate c : candidates) {
            map.put(c.code().toLowerCase(), c);
        }
        return map;
    }

    private static RoutingRule rule(long id, String name, int priority, RoutingConditions conditions,
                                    RoutingStrategy strategy, RoutingTarget... targets) {
        return new RoutingRule(id, 1, name, priority, true, false, conditions, strategy, List.of(targets), "a@b",
                Instant.EPOCH, 0);
    }

    private static RoutingTarget t(String code) {
        return new RoutingTarget(code, 0);
    }

    // ------------------------------------------------------------- matching

    @Test
    void conditionsMatchCurrencyMethodCountryAmountAndCustomerPrefix() {
        RoutingConditions c = new RoutingConditions(Set.of("sar"), Set.of("CARD"), Set.of("SA", "AE"),
                new BigDecimal("10"), new BigDecimal("1000"), "VIP-");
        assertThat(c.matches(payment("10", "SAR", "CARD", "SA", "vip-001"))).isTrue();
        assertThat(c.matches(payment("1000", "SAR", "CARD", "AE", "VIP-9"))).isTrue();
        assertThat(c.matches(payment("9.99", "SAR", "CARD", "SA", "VIP-1"))).isFalse();
        assertThat(c.matches(payment("1000.01", "SAR", "CARD", "SA", "VIP-1"))).isFalse();
        assertThat(c.matches(payment("50", "USD", "CARD", "SA", "VIP-1"))).isFalse();
        assertThat(c.matches(payment("50", "SAR", "BANK_TRANSFER", "SA", "VIP-1"))).isFalse();
        assertThat(c.matches(payment("50", "SAR", "CARD", "KW", "VIP-1"))).isFalse();
        assertThat(c.matches(new RoutingContext(new BigDecimal("50"), "SAR", "CARD", null, "VIP-1", null))).isFalse();
        assertThat(c.matches(payment("50", "SAR", "CARD", "SA", "CUS-1"))).isFalse();
        assertThat(RoutingConditions.none().matches(payment("1", "EUR", "BNPL", null, null))).isTrue();
    }

    @Test
    void invalidRulesAreRejected() {
        assertThatThrownBy(() -> new RoutingConditions(Set.of(), Set.of(), Set.of(), BigDecimal.TEN, BigDecimal.ONE, null))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> new RoutingConditions(Set.of("RIYAL"), Set.of(), Set.of(), null, null, null))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> rule(1, "dup", 10, null, RoutingStrategy.PRIORITY, t("a"), t("A")))
                .hasMessageContaining("only once");
        assertThatThrownBy(() -> rule(1, "w", 10, null, RoutingStrategy.WEIGHTED,
                new RoutingTarget("a", 60), new RoutingTarget("b", 30))).hasMessageContaining("100");
        assertThatThrownBy(() -> new RoutingRule(1L, 1, "default", 1, true, true,
                new RoutingConditions(Set.of("SAR"), Set.of(), Set.of(), null, null, null),
                RoutingStrategy.PRIORITY, List.of(t("a")), "x", Instant.EPOCH, 0))
                .hasMessageContaining("default rule");
        assertThatThrownBy(() -> rule(1, "none", 10, null, RoutingStrategy.PRIORITY)).isInstanceOf(DomainException.class);
    }

    @Test
    void firstMatchingRuleByPriorityWinsAndDisabledRulesAreIgnored() {
        RoutingRule cards = rule(1, "Cards", 20, new RoutingConditions(Set.of(), Set.of("CARD"), Set.of(), null, null, null),
                RoutingStrategy.PRIORITY, t("b"));
        RoutingRule sar = rule(2, "SAR", 10, new RoutingConditions(Set.of("SAR"), Set.of(), Set.of(), null, null, null),
                RoutingStrategy.PRIORITY, t("a"));
        RoutingRule disabled = new RoutingRule(3L, 1, "Off", 1, false, false, RoutingConditions.none(),
                RoutingStrategy.PRIORITY, List.of(t("c")), "x", Instant.EPOCH, 0);
        RoutingPlan plan = engine.plan(List.of(cards, sar, disabled), payment("5", "SAR", "CARD", "SA", "C"),
                providers(healthy("a"), healthy("b"), healthy("c")));
        assertThat(plan.ruleId()).isEqualTo(2L);
        assertThat(plan.first()).contains("a");
    }

    @Test
    void defaultRuleAppliesWhenNothingMatchesAndImplicitDefaultUsesAllActiveProviders() {
        RoutingRule usd = rule(1, "USD", 10, new RoutingConditions(Set.of("USD"), Set.of(), Set.of(), null, null, null),
                RoutingStrategy.PRIORITY, t("a"));
        RoutingRule fallback = new RoutingRule(2L, 1, "Default", 1_000_000, true, true, RoutingConditions.none(),
                RoutingStrategy.PRIORITY, List.of(t("b")), "x", Instant.EPOCH, 0);
        var all = providers(healthy("a"), healthy("b"),
                new ProviderCandidate("c", false, ProviderHealth.HEALTHY, null, null, CircuitState.CLOSED));
        assertThat(engine.plan(List.of(usd, fallback), payment("5", "SAR", "CARD", null, "C"), all).ruleName())
                .isEqualTo("Default");

        RoutingPlan implicit = engine.plan(List.of(usd), payment("5", "SAR", "CARD", null, "C"), all);
        assertThat(implicit.ruleId()).isNull();
        assertThat(implicit.ruleName()).isEqualTo(RoutingEngine.IMPLICIT_DEFAULT);
        assertThat(implicit.eligibleOrder()).containsExactly("a", "b");
    }

    // ----------------------------------------------------------- strategies

    @Test
    void lowestCostOrdersByExpectedFeeWithUnknownFeesLast() {
        RoutingRule rule = rule(1, "Cheap", 10, null, RoutingStrategy.LOWEST_COST, t("a"), t("b"), t("c"));
        var all = providers(
                new ProviderCandidate("a", true, ProviderHealth.HEALTHY, null, null, CircuitState.CLOSED),
                new ProviderCandidate("b", true, ProviderHealth.HEALTHY, null, new BigDecimal("2.50"), CircuitState.CLOSED),
                new ProviderCandidate("c", true, ProviderHealth.HEALTHY, null, new BigDecimal("1.10"), CircuitState.CLOSED));
        RoutingPlan plan = engine.plan(List.of(rule), payment("100", "SAR", "CARD", null, "C"), all);
        assertThat(plan.eligibleOrder()).containsExactly("c", "b", "a");
        assertThat(plan.candidates().get(0).score()).isEqualByComparingTo("1.10");
    }

    @Test
    void lowestCostWithoutAnyFeeDataFallsBackToListedOrder() {
        RoutingRule rule = rule(1, "Cheap", 10, null, RoutingStrategy.LOWEST_COST, t("b"), t("a"));
        RoutingPlan plan = engine.plan(List.of(rule), payment("100", "SAR", "CARD", null, "C"),
                providers(healthy("a"), healthy("b")));
        assertThat(plan.eligibleOrder()).containsExactly("b", "a");
        assertThat(plan.reasons()).anyMatch(r -> r.contains("falling back"));
    }

    @Test
    void highestSuccessRateOrdersByRecentRate() {
        RoutingRule rule = rule(1, "Best", 10, null, RoutingStrategy.HIGHEST_SUCCESS_RATE, t("a"), t("b"), t("c"));
        var all = providers(
                new ProviderCandidate("a", true, ProviderHealth.HEALTHY, new BigDecimal("97.5"), null, CircuitState.CLOSED),
                new ProviderCandidate("b", true, ProviderHealth.UNKNOWN, null, null, CircuitState.CLOSED),
                new ProviderCandidate("c", true, ProviderHealth.HEALTHY, new BigDecimal("99.1"), null, CircuitState.CLOSED));
        assertThat(engine.plan(List.of(rule), payment("1", "SAR", "CARD", null, "C"), all).eligibleOrder())
                .containsExactly("c", "a", "b");
    }

    @Test
    void weightedSplitIsDeterministicPerKeyAndRoughlyProportional() {
        RoutingRule rule = rule(1, "Split", 10, null, RoutingStrategy.WEIGHTED,
                new RoutingTarget("a", 70), new RoutingTarget("b", 30));
        var all = providers(healthy("a"), healthy("b"));
        int a = 0;
        for (int i = 0; i < 2000; i++) {
            RoutingContext ctx = new RoutingContext(BigDecimal.ONE, "SAR", "CARD", null, "C", "pay-" + i);
            String first = engine.plan(List.of(rule), ctx, all).first().orElseThrow();
            String again = engine.plan(List.of(rule), ctx, all).first().orElseThrow();
            assertThat(again).isEqualTo(first);
            if (first.equals("a")) {
                a++;
            }
        }
        assertThat(a).isBetween(1250, 1550);
        RoutingPlan plan = engine.plan(List.of(rule), new RoutingContext(BigDecimal.ONE, "SAR", "CARD", null, "C", "k"), all);
        assertThat(plan.eligibleOrder()).hasSize(2);
    }

    @Test
    void weightedPickMapsBucketsToCumulativeRanges() {
        List<RoutingTarget> targets = List.of(new RoutingTarget("a", 70), new RoutingTarget("b", 30));
        assertThat(WeightedSplit.pick(targets, 0)).isZero();
        assertThat(WeightedSplit.pick(targets, 69)).isZero();
        assertThat(WeightedSplit.pick(targets, 70)).isEqualTo(1);
        assertThat(WeightedSplit.pick(targets, 99)).isEqualTo(1);
        assertThat(WeightedSplit.bucket("same")).isEqualTo(WeightedSplit.bucket("same")).isBetween(0, 99);
    }

    // --------------------------------------------------------------- health

    @Test
    void unhealthyProvidersAreSkippedAndDegradedOnesAreLastResort() {
        RoutingRule rule = rule(1, "All", 10, null, RoutingStrategy.PRIORITY,
                t("down"), t("off"), t("open"), t("degraded"), t("half"), t("ok"), t("ghost"));
        var all = providers(
                new ProviderCandidate("down", true, ProviderHealth.DOWN, null, null, CircuitState.CLOSED),
                new ProviderCandidate("off", false, ProviderHealth.HEALTHY, null, null, CircuitState.CLOSED),
                new ProviderCandidate("open", true, ProviderHealth.HEALTHY, null, null, CircuitState.OPEN),
                new ProviderCandidate("degraded", true, ProviderHealth.DEGRADED, null, null, CircuitState.CLOSED),
                new ProviderCandidate("half", true, ProviderHealth.HEALTHY, null, null, CircuitState.HALF_OPEN),
                healthy("ok"));
        RoutingPlan plan = engine.plan(List.of(rule), payment("1", "SAR", "CARD", null, "C"), all);
        assertThat(plan.eligibleOrder()).containsExactly("ok", "half", "degraded");
        assertThat(plan.candidates()).extracting(CandidateEvaluation::verdict).containsExactly(
                CandidateVerdict.DOWN, CandidateVerdict.INACTIVE, CandidateVerdict.CIRCUIT_OPEN,
                CandidateVerdict.DEGRADED_LAST_RESORT, CandidateVerdict.HALF_OPEN_TRIAL, CandidateVerdict.ELIGIBLE,
                CandidateVerdict.UNKNOWN_PROVIDER);
    }

    @Test
    void noEligibleProviderLeavesAnEmptyPlan() {
        RoutingRule rule = rule(1, "One", 10, null, RoutingStrategy.PRIORITY, t("down"));
        RoutingPlan plan = engine.plan(List.of(rule), payment("1", "SAR", "CARD", null, "C"),
                providers(new ProviderCandidate("down", true, ProviderHealth.DOWN, null, null, CircuitState.CLOSED)));
        assertThat(plan.first()).isEmpty();
        assertThat(plan.reasons()).anyMatch(r -> r.contains("No eligible provider"));
    }
}
