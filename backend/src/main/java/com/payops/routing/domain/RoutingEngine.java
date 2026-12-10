package com.payops.routing.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Picks the rule that applies to a payment and orders its target providers: first by the rule's
 * strategy, then by health (open circuits, inactive and DOWN providers are skipped; half-open
 * providers are tried after healthy ones and DEGRADED providers only as a last resort).
 */
public final class RoutingEngine {

    public static final String IMPLICIT_DEFAULT = "Implicit default (all active providers)";

    /**
     * @param rules     the tenant's rules in any order
     * @param providers the tenant's providers keyed by lower-case code
     */
    public RoutingPlan plan(List<RoutingRule> rules, RoutingContext payment, Map<String, ProviderCandidate> providers) {
        List<String> reasons = new ArrayList<>();
        Optional<RoutingRule> matched = rules.stream()
                .filter(r -> !r.defaultRule() && r.appliesTo(payment))
                .min(Comparator.comparingInt(RoutingRule::priority)
                        .thenComparing(r -> r.id() == null ? Long.MAX_VALUE : r.id()));
        Long ruleId;
        String ruleName;
        RoutingStrategy strategy;
        List<RoutingTarget> targets;
        if (matched.isPresent()) {
            RoutingRule rule = matched.get();
            ruleId = rule.id();
            ruleName = rule.name();
            strategy = rule.strategy();
            targets = rule.targets();
            reasons.add("Rule '" + rule.name() + "' (priority " + rule.priority() + ") matched the payment");
        } else {
            Optional<RoutingRule> fallback = rules.stream().filter(r -> r.defaultRule() && r.enabled()).findFirst();
            if (fallback.isPresent()) {
                RoutingRule rule = fallback.get();
                ruleId = rule.id();
                ruleName = rule.name();
                strategy = rule.strategy();
                targets = rule.targets();
                reasons.add("No rule matched; the default rule '" + rule.name() + "' applies");
            } else {
                ruleId = null;
                ruleName = IMPLICIT_DEFAULT;
                strategy = RoutingStrategy.HIGHEST_SUCCESS_RATE;
                targets = providers.entrySet().stream()
                        .filter(e -> e.getValue().active())
                        .sorted(Map.Entry.comparingByKey())
                        .map(e -> new RoutingTarget(e.getValue().code(), 0))
                        .toList();
                reasons.add("No rule matched and no default rule is configured; all active providers are candidates");
            }
        }

        List<Ranked> ranked = rank(strategy, targets, payment, providers, reasons);
        List<CandidateEvaluation> evaluations = new ArrayList<>();
        List<String> healthy = new ArrayList<>();
        List<String> trial = new ArrayList<>();
        List<String> lastResort = new ArrayList<>();
        int rank = 1;
        for (Ranked r : ranked) {
            ProviderCandidate provider = providers.get(r.target().key());
            CandidateVerdict verdict = provider == null ? CandidateVerdict.UNKNOWN_PROVIDER : provider.verdict();
            String code = provider == null ? r.target().providerCode() : provider.code();
            evaluations.add(new CandidateEvaluation(code, rank++, verdict, r.score(), detail(verdict, r.note())));
            switch (verdict) {
                case ELIGIBLE -> healthy.add(code);
                case HALF_OPEN_TRIAL -> trial.add(code);
                case DEGRADED_LAST_RESORT -> lastResort.add(code);
                default -> reasons.add(code + " skipped: " + skipReason(verdict));
            }
        }
        List<String> eligible = new ArrayList<>(healthy);
        eligible.addAll(trial);
        eligible.addAll(lastResort);
        if (eligible.isEmpty()) {
            reasons.add("No eligible provider is left");
        } else if (healthy.isEmpty()) {
            reasons.add("No fully healthy provider is available; using " + eligible.get(0)
                    + (trial.isEmpty() ? " (degraded, last resort)" : " (circuit half-open, trial)"));
        }
        return new RoutingPlan(ruleId, ruleName, strategy, evaluations, eligible, reasons);
    }

    private record Ranked(RoutingTarget target, BigDecimal score, String note) {
    }

    private static List<Ranked> rank(RoutingStrategy strategy, List<RoutingTarget> targets, RoutingContext payment,
                                     Map<String, ProviderCandidate> providers, List<String> reasons) {
        return switch (strategy) {
            case PRIORITY -> {
                reasons.add("Strategy PRIORITY: targets are tried in the listed order");
                yield targets.stream().map(t -> new Ranked(t, null, "listed position")).toList();
            }
            case LOWEST_COST -> {
                List<Ranked> list = targets.stream().map(t -> {
                    ProviderCandidate p = providers.get(t.key());
                    BigDecimal fee = p == null ? null : p.expectedFee();
                    return new Ranked(t, fee, fee == null ? "no fee data" : "expected fee " + fee.toPlainString()
                            + (payment.currency() == null ? "" : " " + payment.currency()));
                }).toList();
                boolean anyFee = list.stream().anyMatch(r -> r.score() != null);
                reasons.add(anyFee
                        ? "Strategy LOWEST_COST: cheapest expected fee first; providers without fee data go last"
                        : "Strategy LOWEST_COST: no fee data for any target, falling back to the listed order");
                yield sortStable(list, Comparator.nullsLast(Comparator.<BigDecimal>naturalOrder()));
            }
            case HIGHEST_SUCCESS_RATE -> {
                List<Ranked> list = targets.stream().map(t -> {
                    ProviderCandidate p = providers.get(t.key());
                    BigDecimal rate = p == null ? null : p.successRate();
                    return new Ranked(t, rate, rate == null ? "no recent success rate"
                            : "success rate " + rate.stripTrailingZeros().toPlainString() + "%");
                }).toList();
                reasons.add("Strategy HIGHEST_SUCCESS_RATE: best recent success rate first; unknown rates go last");
                yield sortStable(list, Comparator.nullsLast(Comparator.<BigDecimal>reverseOrder()));
            }
            case WEIGHTED -> {
                int bucket = WeightedSplit.bucket(payment.routingKey());
                int picked = WeightedSplit.pick(targets, bucket);
                RoutingTarget winner = targets.get(picked);
                reasons.add(String.format(Locale.ROOT,
                        "Strategy WEIGHTED: payment key falls in bucket %d of 100, which maps to %s (%d%%)",
                        bucket, winner.providerCode(), winner.weight()));
                List<Ranked> list = new ArrayList<>();
                list.add(new Ranked(winner, BigDecimal.valueOf(winner.weight()), "selected by the split"));
                List<RoutingTarget> rest = new ArrayList<>(targets);
                rest.remove(picked);
                rest.stream().sorted(Comparator.comparingInt(RoutingTarget::weight).reversed())
                        .forEach(t -> list.add(new Ranked(t, BigDecimal.valueOf(t.weight()), "fallback")));
                yield list;
            }
        };
    }

    private static List<Ranked> sortStable(List<Ranked> list, Comparator<BigDecimal> byScore) {
        List<Ranked> copy = new ArrayList<>(list);
        copy.sort(Comparator.comparing(Ranked::score, byScore)); // List.sort is stable
        return copy;
    }

    private static String detail(CandidateVerdict verdict, String note) {
        return switch (verdict) {
            case ELIGIBLE -> note;
            case HALF_OPEN_TRIAL -> note + "; circuit half-open (trial)";
            case DEGRADED_LAST_RESORT -> note + "; degraded, last resort";
            default -> note + "; " + skipReason(verdict);
        };
    }

    private static String skipReason(CandidateVerdict verdict) {
        return switch (verdict) {
            case UNKNOWN_PROVIDER -> "not in the provider catalogue";
            case INACTIVE -> "provider is inactive";
            case DOWN -> "provider health is critical";
            case CIRCUIT_OPEN -> "circuit open after consecutive failures";
            default -> verdict.name();
        };
    }
}
