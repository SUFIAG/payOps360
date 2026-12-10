package com.payops.fraud.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Evaluates a payment against an organisation's rule set and lists. Pure and in-process: the
 * only I/O is the {@link PaymentHistory} the caller supplies, asked only by velocity and
 * new-customer rules that are enabled.
 *
 * <ol>
 *   <li>An active allow-list match returns ALLOW at once (it wins over everything, block lists included).</li>
 *   <li>An active block-list match forces BLOCK.</li>
 *   <li>Every enabled rule is evaluated. ACTIVE rules add their weight to the score, SHADOW rules
 *       to the shadow score only.</li>
 *   <li>The score is banded by the thresholds into ALLOW / REVIEW / BLOCK.</li>
 * </ol>
 */
public final class FraudEngine {

    private FraudEngine() {
    }

    public static FraudEvaluation evaluate(FraudRuleSet ruleSet, List<FraudListEntry> lists, FraudSubject subject,
                                           PaymentHistory history, Instant now) {
        Integer version = ruleSet.isPublished() ? ruleSet.version() : null;
        List<FraudListEntry> active = lists.stream().filter(e -> e.activeAt(now)).toList();

        Optional<FraudListEntry> allowed = active.stream()
                .filter(e -> e.listType() == ListType.ALLOW && e.matches(subject)).findFirst();
        if (allowed.isPresent()) {
            FraudListEntry e = allowed.get();
            return new FraudEvaluation(FraudDecision.ALLOW, 0, 0, FraudDecision.ALLOW,
                    List.of(new FraudReason(FraudReason.ALLOW_LIST, null, 0, RuleMode.ACTIVE,
                            "Allow-listed " + e.kind() + " " + e.value())), version);
        }

        List<FraudReason> reasons = new ArrayList<>();
        Optional<FraudListEntry> blocked = active.stream()
                .filter(e -> e.listType() == ListType.BLOCK && e.matches(subject)).findFirst();
        blocked.ifPresent(e -> reasons.add(new FraudReason(FraudReason.BLOCK_LIST, null, 0, RuleMode.ACTIVE,
                "Block-listed " + e.kind() + " " + e.value())));

        int score = 0;
        int shadowScore = 0;
        for (FraudRule rule : ruleSet.rules()) {
            if (!rule.enabled()) {
                continue;
            }
            String detail = fires(rule, subject, history);
            if (detail == null) {
                continue;
            }
            reasons.add(new FraudReason(rule.name(), rule.type(), rule.weight(), rule.mode(), detail));
            if (rule.mode() == RuleMode.ACTIVE) {
                score = cap(score + rule.weight());
            } else {
                shadowScore = cap(shadowScore + rule.weight());
            }
        }

        FraudThresholds t = ruleSet.thresholds();
        FraudDecision decision = blocked.isPresent() ? FraudDecision.BLOCK : t.decide(score);
        FraudDecision shadowDecision = blocked.isPresent() ? FraudDecision.BLOCK : t.decide(cap(score + shadowScore));
        return new FraudEvaluation(decision, score, shadowScore, shadowDecision, reasons, version);
    }

    /** Null when the rule does not fire, else the explanation. */
    static String fires(FraudRule rule, FraudSubject s, PaymentHistory history) {
        return switch (rule.type()) {
            case VELOCITY_COUNT -> {
                long count = history.countWithin(Duration.ofMinutes(rule.windowMinutes())) + 1;
                yield count > rule.threshold().longValue()
                        ? count + " payments in " + rule.windowMinutes() + " min (limit " + rule.threshold().longValue() + ")"
                        : null;
            }
            case VELOCITY_AMOUNT -> {
                if (!currencyApplies(rule, s)) {
                    yield null;
                }
                BigDecimal total = history.amountWithin(Duration.ofMinutes(rule.windowMinutes())).add(s.amount());
                yield total.compareTo(rule.threshold()) > 0
                        ? plain(total) + " " + s.currency() + " in " + rule.windowMinutes() + " min (limit "
                        + plain(rule.threshold()) + ")"
                        : null;
            }
            case AMOUNT_ABOVE -> currencyApplies(rule, s) && s.amount().compareTo(rule.threshold()) > 0
                    ? "Amount " + plain(s.amount()) + " " + s.currency() + " above " + plain(rule.threshold())
                    : null;
            case COUNTRY_IN_LIST -> s.country() != null && rule.values().contains(s.country())
                    ? "Country " + s.country() + " is listed" : null;
            case CUSTOMER_IN_LIST -> rule.values().contains(s.customerRef())
                    ? "Customer " + s.customerRef() + " is listed" : null;
            case BIN_IN_LIST -> s.cardBin() != null && rule.values().stream().anyMatch(s.cardBin()::startsWith)
                    ? "Card BIN " + s.cardBin() + " is listed" : null;
            case NEW_CUSTOMER_HIGH_AMOUNT -> currencyApplies(rule, s) && s.amount().compareTo(rule.threshold()) > 0
                    && history.isNewCustomer()
                    ? "First payment of the customer is " + plain(s.amount()) + " " + s.currency() + " (limit "
                    + plain(rule.threshold()) + ")"
                    : null;
            case CURRENCY_MISMATCH -> {
                Optional<String> local = CountryCurrencies.localCurrency(s.country());
                yield local.isPresent() && !local.get().equals(s.currency()) && !rule.values().contains(s.currency())
                        ? "Currency " + s.currency() + " is not the local currency " + local.get() + " of " + s.country()
                        : null;
            }
            case UNUSUAL_HOUR -> inHours(s.localHour(), rule.startHour(), rule.endHour())
                    ? "Payment at " + s.localHour() + ":00 local time (window " + rule.startHour() + "-"
                    + rule.endHour() + ")"
                    : null;
            case MODEL_SCORE_ABOVE -> s.modelScore() >= rule.threshold().intValue()
                    ? "Risk model score " + s.modelScore() + " (limit " + rule.threshold().intValue() + ")" : null;
        };
    }

    /** [start, end) on a 24-hour clock; wraps past midnight when start > end. */
    static boolean inHours(int hour, int start, int end) {
        return start < end ? hour >= start && hour < end : hour >= start || hour < end;
    }

    private static boolean currencyApplies(FraudRule rule, FraudSubject s) {
        return rule.currency() == null || rule.currency().equals(s.currency());
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static int cap(int score) {
        return Math.min(score, FraudThresholds.MAX);
    }
}
