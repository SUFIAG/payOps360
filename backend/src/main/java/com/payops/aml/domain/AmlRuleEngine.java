package com.payops.aml.domain;

import com.payops.payment.domain.PaymentScreeningStatus;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.domain.Severity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Evaluates one payment against an organisation's AML rules. Pure: everything it needs is passed
 * in, so the same payment always produces the same hits.
 *
 * <p>Windows are measured back from the evaluated payment's creation time and include both ends:
 * a payment created exactly {@code windowHours} earlier counts. Thresholds are inclusive ("at
 * least"), except the structuring band, which stops just under the reporting threshold.
 */
public final class AmlRuleEngine {

    /** The structuring band starts at this share of the reporting threshold. */
    public static final BigDecimal STRUCTURING_BAND = new BigDecimal("0.90");
    /** ROUND_AMOUNTS: amounts that are whole multiples of this, in the payment currency. */
    public static final BigDecimal ROUND_UNIT = new BigDecimal("1000");

    private AmlRuleEngine() {
    }

    /** Hits of every enabled rule, in rule order. A rule missing from {@code rules} runs with its defaults. */
    public static List<RuleHit> evaluate(MonitoredPayment payment, CustomerHistory history,
                                         Map<AmlRuleType, AmlRuleConfig> rules) {
        List<RuleHit> hits = new ArrayList<>();
        for (AmlRuleType type : AmlRuleType.values()) {
            AmlRuleConfig config = rules.getOrDefault(type, type.defaults());
            if (!config.enabled()) {
                continue;
            }
            RuleHit hit = switch (type) {
                case STRUCTURING -> structuring(payment, history, config);
                case LARGE_TRANSACTION -> large(payment, config);
                case HIGH_VELOCITY -> velocity(payment, history, config);
                case HIGH_RISK_JURISDICTION -> jurisdiction(payment, config);
                case RAPID_IN_OUT -> rapidInOut(payment, config);
                case ROUND_AMOUNTS -> roundAmounts(payment, history, config);
                case DORMANT_REACTIVATION -> dormant(payment, history, config);
                case SANCTIONS_HIT -> sanctions(payment, history);
            };
            if (hit != null && !(type.aggregate() && alreadyAlerted(payment, history, type, config.windowHours()))) {
                hits.add(hit);
            }
        }
        return hits;
    }

    /** Hours of history the enabled rules need. */
    public static int lookbackHours(Map<AmlRuleType, AmlRuleConfig> rules) {
        int hours = 0;
        for (AmlRuleType type : AmlRuleType.values()) {
            AmlRuleConfig config = rules.getOrDefault(type, type.defaults());
            if (config.enabled() && config.windowHours() != null) {
                hours = Math.max(hours, config.windowHours());
            }
        }
        return hours;
    }

    // ------------------------------------------------------------------------ rules

    static RuleHit structuring(MonitoredPayment p, CustomerHistory h, AmlRuleConfig c) {
        BigDecimal threshold = c.amountThreshold();
        BigDecimal floor = threshold.multiply(STRUCTURING_BAND).setScale(2, RoundingMode.HALF_UP);
        Predicate<MonitoredPayment> inBand = x -> x.amountSar().compareTo(floor) >= 0
                && x.amountSar().compareTo(threshold) < 0;
        if (!inBand.test(p)) {
            return null;
        }
        List<MonitoredPayment> band = inWindow(p, h, c.windowHours(), inBand);
        if (band.size() < c.countThreshold()) {
            return null;
        }
        BigDecimal total = sum(band);
        return hit(AmlRuleType.STRUCTURING, AmlRuleType.STRUCTURING.severity(),
                band.size() + " payments between SAR " + plain(floor) + " and SAR " + plain(threshold)
                        + " within " + c.windowHours() + "h (total SAR " + plain(total)
                        + "): possible structuring below the reporting threshold",
                band, facts("count", band.size(), "totalSar", plain(total), "thresholdSar", plain(threshold),
                        "bandFloorSar", plain(floor), "windowHours", c.windowHours(), "minCount", c.countThreshold()));
    }

    static RuleHit large(MonitoredPayment p, AmlRuleConfig c) {
        if (p.amountSar().compareTo(c.amountThreshold()) < 0) {
            return null;
        }
        return hit(AmlRuleType.LARGE_TRANSACTION, AmlRuleType.LARGE_TRANSACTION.severity(),
                "Single payment of SAR " + plain(p.amountSar()) + " at or above the SAR "
                        + plain(c.amountThreshold()) + " threshold",
                List.of(p), facts("amountSar", plain(p.amountSar()), "thresholdSar", plain(c.amountThreshold())));
    }

    static RuleHit velocity(MonitoredPayment p, CustomerHistory h, AmlRuleConfig c) {
        List<MonitoredPayment> window = inWindow(p, h, c.windowHours(), x -> true);
        BigDecimal total = sum(window);
        boolean byCount = window.size() >= c.countThreshold();
        boolean byAmount = total.compareTo(c.amountThreshold()) >= 0;
        if (!byCount && !byAmount) {
            return null;
        }
        String reason = window.size() + " payments totalling SAR " + plain(total) + " within " + c.windowHours()
                + "h (limits: " + c.countThreshold() + " payments or SAR " + plain(c.amountThreshold()) + ")";
        return hit(AmlRuleType.HIGH_VELOCITY, AmlRuleType.HIGH_VELOCITY.severity(), reason, window,
                facts("count", window.size(), "totalSar", plain(total), "maxCount", c.countThreshold(),
                        "maxTotalSar", plain(c.amountThreshold()), "windowHours", c.windowHours(),
                        "trigger", byCount && byAmount ? "COUNT_AND_AMOUNT" : byCount ? "COUNT" : "AMOUNT"));
    }

    static RuleHit jurisdiction(MonitoredPayment p, AmlRuleConfig c) {
        if (p.country() == null || !c.countries().contains(p.country())) {
            return null;
        }
        Severity severity = HighRiskJurisdictions.FATF_CALL_FOR_ACTION.contains(p.country())
                ? Severity.CRITICAL : AmlRuleType.HIGH_RISK_JURISDICTION.severity();
        return hit(AmlRuleType.HIGH_RISK_JURISDICTION, severity,
                "Counterparty country " + p.country() + " is on the high-risk jurisdiction list",
                List.of(p), facts("country", p.country(), "amountSar", plain(p.amountSar())));
    }

    static RuleHit rapidInOut(MonitoredPayment p, AmlRuleConfig c) {
        if (p.status() != PaymentStatus.REFUNDED || p.statusChangedAt() == null
                || p.amountSar().compareTo(c.amountThreshold()) < 0) {
            return null;
        }
        Duration held = Duration.between(p.createdAt(), p.statusChangedAt());
        if (held.isNegative() || held.compareTo(Duration.ofHours(c.windowHours())) > 0) {
            return null;
        }
        return hit(AmlRuleType.RAPID_IN_OUT, AmlRuleType.RAPID_IN_OUT.severity(),
                "SAR " + plain(p.amountSar()) + " paid in and refunded after " + hours(held) + "h (limit "
                        + c.windowHours() + "h)",
                List.of(p), facts("amountSar", plain(p.amountSar()), "heldMinutes", held.toMinutes(),
                        "windowHours", c.windowHours(), "thresholdSar", plain(c.amountThreshold())));
    }

    static RuleHit roundAmounts(MonitoredPayment p, CustomerHistory h, AmlRuleConfig c) {
        Predicate<MonitoredPayment> round = x -> isRound(x.amount()) && x.amountSar().compareTo(c.amountThreshold()) >= 0;
        if (!round.test(p)) {
            return null;
        }
        List<MonitoredPayment> rounds = inWindow(p, h, c.windowHours(), round);
        if (rounds.size() < c.countThreshold()) {
            return null;
        }
        return hit(AmlRuleType.ROUND_AMOUNTS, AmlRuleType.ROUND_AMOUNTS.severity(),
                rounds.size() + " round-amount payments (multiples of " + plain(ROUND_UNIT) + ", each at least SAR "
                        + plain(c.amountThreshold()) + ") within " + c.windowHours() + "h",
                rounds, facts("count", rounds.size(), "totalSar", plain(sum(rounds)), "minCount", c.countThreshold(),
                        "windowHours", c.windowHours(), "minAmountSar", plain(c.amountThreshold())));
    }

    static RuleHit dormant(MonitoredPayment p, CustomerHistory h, AmlRuleConfig c) {
        Instant previous = h.previousActivityAt();
        if (previous == null || p.amountSar().compareTo(c.amountThreshold()) < 0) {
            return null;
        }
        long idleDays = Duration.between(previous, p.createdAt()).toDays();
        if (idleDays < c.dormantDays()) {
            return null;
        }
        return hit(AmlRuleType.DORMANT_REACTIVATION, AmlRuleType.DORMANT_REACTIVATION.severity(),
                "Customer inactive for " + idleDays + " days, then a payment of SAR " + plain(p.amountSar()),
                List.of(p), facts("idleDays", idleDays, "dormantDays", c.dormantDays(), "amountSar",
                        plain(p.amountSar()), "previousActivityAt", previous.toString()));
    }

    static RuleHit sanctions(MonitoredPayment p, CustomerHistory h) {
        PaymentScreeningStatus s = p.screeningStatus();
        if (s != PaymentScreeningStatus.POTENTIAL_MATCH && s != PaymentScreeningStatus.CONFIRMED_MATCH) {
            return null;
        }
        boolean confirmed = s == PaymentScreeningStatus.CONFIRMED_MATCH;
        String hits = h.screeningHits().isEmpty() ? "" : " (" + String.join(", ", h.screeningHits()) + ")";
        return hit(AmlRuleType.SANCTIONS_HIT, confirmed ? Severity.CRITICAL : AmlRuleType.SANCTIONS_HIT.severity(),
                (confirmed ? "Confirmed" : "Potential") + " sanctions screening match on the counterparty" + hits,
                List.of(p), facts("screeningStatus", s.name(), "screeningHits", String.join(",", h.screeningHits())));
    }

    // ---------------------------------------------------------------------- helpers

    /** The evaluated payment plus the customer's payments matching {@code filter} in the window, oldest first. */
    static List<MonitoredPayment> inWindow(MonitoredPayment p, CustomerHistory h, int windowHours,
                                           Predicate<MonitoredPayment> filter) {
        Instant from = p.createdAt().minus(Duration.ofHours(windowHours));
        List<MonitoredPayment> result = new ArrayList<>();
        for (MonitoredPayment x : h.recent()) {
            if (x.id() != p.id() && !x.createdAt().isBefore(from) && !x.createdAt().isAfter(p.createdAt())
                    && filter.test(x)) {
                result.add(x);
            }
        }
        result.add(p);
        result.sort(Comparator.comparing(MonitoredPayment::createdAt).thenComparing(MonitoredPayment::id));
        return result;
    }

    /** True when the same aggregate rule already alerted for this customer on another payment in the window. */
    static boolean alreadyAlerted(MonitoredPayment p, CustomerHistory h, AmlRuleType rule, Integer windowHours) {
        Instant from = p.createdAt().minus(Duration.ofHours(windowHours == null ? 0 : windowHours));
        return h.priorAlerts().stream().anyMatch(a -> a.rule() == rule && !a.paymentReference().equals(p.reference())
                && !a.observedAt().isBefore(from) && !a.observedAt().isAfter(p.createdAt()));
    }

    static boolean isRound(BigDecimal amount) {
        return amount.signum() > 0 && amount.remainder(ROUND_UNIT).signum() == 0;
    }

    private static BigDecimal sum(List<MonitoredPayment> payments) {
        return payments.stream().map(MonitoredPayment::amountSar).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String plain(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String hours(Duration d) {
        return BigDecimal.valueOf(d.toMinutes()).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP).toPlainString();
    }

    private static Map<String, String> facts(Object... keyValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], String.valueOf(keyValues[i + 1]));
        }
        return map;
    }

    private static RuleHit hit(AmlRuleType rule, Severity severity, String reason, List<MonitoredPayment> payments,
                               Map<String, String> facts) {
        return new RuleHit(rule, severity, reason, payments.stream().map(MonitoredPayment::reference).toList(), facts);
    }
}
