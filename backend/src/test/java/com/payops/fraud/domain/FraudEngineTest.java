package com.payops.fraud.domain;

import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FraudEngineTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

    // ------------------------------------------------------------------ helpers

    private static FraudSubject subject(String amount) {
        return new FraudSubject("cust-1", new BigDecimal(amount), "SAR", "SA", null, null, 10, 14);
    }

    private static FraudRule rule(FraudRuleType type, int weight, String threshold, Integer window, List<String> values) {
        return new FraudRule("r1", type.name(), type, weight, true, RuleMode.ACTIVE,
                threshold == null ? null : new BigDecimal(threshold), window, null, values, null, null);
    }

    private static FraudRuleSet set(FraudRule... rules) {
        return new FraudRuleSet(1, 3, List.of(rules), new FraudThresholds(50, 80), null, "t", NOW);
    }

    private static FraudEvaluation eval(FraudRuleSet set, FraudSubject s, PaymentHistory h) {
        return FraudEngine.evaluate(set, List.of(), s, h, NOW);
    }

    private static PaymentHistory history(long count, String amount, boolean newCustomer) {
        return new PaymentHistory() {
            @Override
            public long countWithin(Duration window) {
                return count;
            }

            @Override
            public BigDecimal amountWithin(Duration window) {
                return new BigDecimal(amount);
            }

            @Override
            public boolean isNewCustomer() {
                return newCustomer;
            }
        };
    }

    private static boolean fires(FraudRule rule, FraudSubject s, PaymentHistory h) {
        return FraudEngine.fires(rule, s, h) != null;
    }

    private static FraudListEntry entry(ListType type, ListKind kind, String value, Instant expiresAt) {
        return new FraudListEntry(1L, 1, type, kind, value, null, expiresAt, "t", NOW);
    }

    // ------------------------------------------------------------------ rule types at thresholds

    @Nested
    class RuleTypes {

        @Test
        void velocityCountFiresOnlyAboveTheLimitIncludingThisPayment() {
            FraudRule r = rule(FraudRuleType.VELOCITY_COUNT, 40, "3", 60, null);
            assertThat(fires(r, subject("10"), history(2, "0", false))).isFalse(); // 3rd payment: at limit
            assertThat(fires(r, subject("10"), history(3, "0", false))).isTrue();  // 4th payment
        }

        @Test
        void velocityAmountAddsThisPaymentToTheWindowTotal() {
            FraudRule r = rule(FraudRuleType.VELOCITY_AMOUNT, 40, "1000", 60, null);
            assertThat(fires(r, subject("400"), history(2, "600", false))).isFalse(); // exactly 1000
            assertThat(fires(r, subject("400.01"), history(2, "600", false))).isTrue();
        }

        @Test
        void amountRulesRespectTheirCurrency() {
            FraudRule sarOnly = new FraudRule("r1", "big", FraudRuleType.AMOUNT_ABOVE, 30, true, RuleMode.ACTIVE,
                    new BigDecimal("5000"), null, "SAR", null, null, null);
            assertThat(fires(sarOnly, subject("5000"), PaymentHistory.NONE)).isFalse();
            assertThat(fires(sarOnly, subject("5000.01"), PaymentHistory.NONE)).isTrue();
            FraudSubject usd = new FraudSubject("c", new BigDecimal("9999"), "USD", "SA", null, null, 0, 1);
            assertThat(fires(sarOnly, usd, PaymentHistory.NONE)).isFalse();
        }

        @Test
        void countryInList() {
            FraudRule r = rule(FraudRuleType.COUNTRY_IN_LIST, 30, null, null, List.of("ng", "KP"));
            assertThat(r.values()).containsExactly("NG", "KP");
            assertThat(fires(r, new FraudSubject("c", BigDecimal.ONE, "SAR", "ng", null, null, 0, 1),
                    PaymentHistory.NONE)).isTrue();
            assertThat(fires(r, subject("1"), PaymentHistory.NONE)).isFalse();
            assertThat(fires(r, new FraudSubject("c", BigDecimal.ONE, "SAR", null, null, null, 0, 1),
                    PaymentHistory.NONE)).isFalse();
        }

        @Test
        void customerInListIsCaseSensitiveExactMatch() {
            FraudRule r = rule(FraudRuleType.CUSTOMER_IN_LIST, 30, null, null, List.of("cust-1"));
            assertThat(fires(r, subject("1"), PaymentHistory.NONE)).isTrue();
            assertThat(fires(r, new FraudSubject("CUST-1", BigDecimal.ONE, "SAR", "SA", null, null, 0, 1),
                    PaymentHistory.NONE)).isFalse();
        }

        @Test
        void binInListMatchesByPrefixAndNeedsABin() {
            FraudRule r = rule(FraudRuleType.BIN_IN_LIST, 30, null, null, List.of("4111"));
            assertThat(fires(r, new FraudSubject("c", BigDecimal.ONE, "SAR", "SA", "411111", null, 0, 1),
                    PaymentHistory.NONE)).isTrue();
            assertThat(fires(r, new FraudSubject("c", BigDecimal.ONE, "SAR", "SA", "511111", null, 0, 1),
                    PaymentHistory.NONE)).isFalse();
            assertThat(fires(r, subject("1"), PaymentHistory.NONE)).isFalse();
        }

        @Test
        void newCustomerHighAmountNeedsBothConditions() {
            FraudRule r = rule(FraudRuleType.NEW_CUSTOMER_HIGH_AMOUNT, 30, "2000", null, null);
            assertThat(fires(r, subject("2000"), history(0, "0", true))).isFalse();
            assertThat(fires(r, subject("2000.5"), history(0, "0", true))).isTrue();
            assertThat(fires(r, subject("2000.5"), history(0, "0", false))).isFalse();
        }

        @Test
        void currencyMismatchUsesTheCountrysLocalCurrencyAndToleratedValues() {
            FraudRule r = rule(FraudRuleType.CURRENCY_MISMATCH, 20, null, null, List.of("usd"));
            assertThat(fires(r, subject("1"), PaymentHistory.NONE)).isFalse(); // SAR in SA
            FraudSubject eurInSa = new FraudSubject("c", BigDecimal.ONE, "EUR", "SA", null, null, 0, 1);
            assertThat(fires(r, eurInSa, PaymentHistory.NONE)).isTrue();
            FraudSubject usdInSa = new FraudSubject("c", BigDecimal.ONE, "USD", "SA", null, null, 0, 1);
            assertThat(fires(r, usdInSa, PaymentHistory.NONE)).isFalse(); // tolerated
            FraudSubject unknownCountry = new FraudSubject("c", BigDecimal.ONE, "EUR", "ZZ", null, null, 0, 1);
            assertThat(fires(r, unknownCountry, PaymentHistory.NONE)).isFalse();
        }

        @Test
        void unusualHourIsHalfOpenAndWrapsMidnight() {
            FraudRule night = new FraudRule("r1", "night", FraudRuleType.UNUSUAL_HOUR, 15, true, RuleMode.ACTIVE,
                    null, null, null, null, 23, 5);
            assertThat(fires(night, atHour(23), PaymentHistory.NONE)).isTrue();
            assertThat(fires(night, atHour(0), PaymentHistory.NONE)).isTrue();
            assertThat(fires(night, atHour(4), PaymentHistory.NONE)).isTrue();
            assertThat(fires(night, atHour(5), PaymentHistory.NONE)).isFalse();
            assertThat(fires(night, atHour(22), PaymentHistory.NONE)).isFalse();
            assertThat(FraudEngine.inHours(2, 1, 4)).isTrue();
            assertThat(FraudEngine.inHours(4, 1, 4)).isFalse();
        }

        @Test
        void modelScoreFiresAtOrAboveTheThreshold() {
            FraudRule r = rule(FraudRuleType.MODEL_SCORE_ABOVE, 50, "60", null, null);
            assertThat(fires(r, new FraudSubject("c", BigDecimal.ONE, "SAR", "SA", null, null, 59, 1),
                    PaymentHistory.NONE)).isFalse();
            assertThat(fires(r, new FraudSubject("c", BigDecimal.ONE, "SAR", "SA", null, null, 60, 1),
                    PaymentHistory.NONE)).isTrue();
        }

        private FraudSubject atHour(int hour) {
            return new FraudSubject("c", BigDecimal.ONE, "SAR", "SA", null, null, 0, hour);
        }
    }

    // ------------------------------------------------------------------ decisions

    @Test
    void scoreIsBandedByTheThresholds() {
        FraudThresholds t = new FraudThresholds(50, 80);
        assertThat(t.decide(49)).isEqualTo(FraudDecision.ALLOW);
        assertThat(t.decide(50)).isEqualTo(FraudDecision.REVIEW);
        assertThat(t.decide(79)).isEqualTo(FraudDecision.REVIEW);
        assertThat(t.decide(80)).isEqualTo(FraudDecision.BLOCK);
    }

    @Test
    void thresholdsMustBeOrdered() {
        assertThatThrownBy(() -> new FraudThresholds(80, 80)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> new FraudThresholds(0, 10)).isInstanceOf(DomainException.class);
    }

    @Test
    void weightsOfFiredActiveRulesAddUp() {
        FraudRule big = new FraudRule("a", "big", FraudRuleType.AMOUNT_ABOVE, 30, true, RuleMode.ACTIVE,
                new BigDecimal("100"), null, null, null, null, null);
        FraudRule model = new FraudRule("b", "model", FraudRuleType.MODEL_SCORE_ABOVE, 25, true, RuleMode.ACTIVE,
                new BigDecimal("5"), null, null, null, null, null);
        FraudEvaluation e = eval(set(big, model), subject("500"), PaymentHistory.NONE);
        assertThat(e.score()).isEqualTo(55);
        assertThat(e.decision()).isEqualTo(FraudDecision.REVIEW);
        assertThat(e.ruleSetVersion()).isEqualTo(3);
        assertThat(e.reasons()).extracting(FraudReason::rule).containsExactly("big", "model");
    }

    @Test
    void disabledRulesAreIgnored() {
        FraudRule off = new FraudRule("a", "big", FraudRuleType.AMOUNT_ABOVE, 90, false, RuleMode.ACTIVE,
                new BigDecimal("1"), null, null, null, null, null);
        FraudEvaluation e = eval(set(off), subject("500"), PaymentHistory.NONE);
        assertThat(e.decision()).isEqualTo(FraudDecision.ALLOW);
        assertThat(e.reasons()).isEmpty();
    }

    @Test
    void shadowRulesAreReportedButNotEnforced() {
        FraudRule shadow = new FraudRule("a", "big", FraudRuleType.AMOUNT_ABOVE, 90, true, RuleMode.SHADOW,
                new BigDecimal("100"), null, null, null, null, null);
        FraudEvaluation e = eval(set(shadow), subject("500"), PaymentHistory.NONE);
        assertThat(e.decision()).isEqualTo(FraudDecision.ALLOW);
        assertThat(e.score()).isZero();
        assertThat(e.shadowScore()).isEqualTo(90);
        assertThat(e.shadowDecision()).isEqualTo(FraudDecision.BLOCK);
        assertThat(e.shadowEscalates()).isTrue();
        assertThat(e.reasonSummaries()).singleElement().asString().startsWith("[shadow] big (+90)");
    }

    @Test
    void organisationWithoutRuleSetAllowsWithoutVersion() {
        FraudEvaluation e = FraudEngine.evaluate(FraudRuleSet.none(1), List.of(), subject("1000000"),
                PaymentHistory.NONE, NOW);
        assertThat(e.decision()).isEqualTo(FraudDecision.ALLOW);
        assertThat(e.ruleSetVersion()).isNull();
    }

    // ------------------------------------------------------------------ lists

    @Test
    void allowListWinsOverBlockListAndRules() {
        FraudRule big = new FraudRule("a", "big", FraudRuleType.AMOUNT_ABOVE, 500, true, RuleMode.ACTIVE,
                new BigDecimal("1"), null, null, null, null, null);
        List<FraudListEntry> lists = List.of(entry(ListType.BLOCK, ListKind.COUNTRY, "SA", null),
                entry(ListType.ALLOW, ListKind.CUSTOMER, "cust-1", null));
        FraudEvaluation e = FraudEngine.evaluate(set(big), lists, subject("500"), PaymentHistory.NONE, NOW);
        assertThat(e.decision()).isEqualTo(FraudDecision.ALLOW);
        assertThat(e.score()).isZero();
        assertThat(e.reasons()).singleElement().extracting(FraudReason::rule).isEqualTo(FraudReason.ALLOW_LIST);
    }

    @Test
    void blockListForcesBlockEvenWithoutRules() {
        List<FraudListEntry> lists = List.of(entry(ListType.BLOCK, ListKind.EMAIL_DOMAIN, "@Mailinator.com", null));
        FraudSubject s = new FraudSubject("c", BigDecimal.ONE, "SAR", "SA", null,
                FraudSubject.domainOf("x@mailinator.com"), 0, 1);
        FraudEvaluation e = FraudEngine.evaluate(FraudRuleSet.none(1), lists, s, PaymentHistory.NONE, NOW);
        assertThat(e.decision()).isEqualTo(FraudDecision.BLOCK);
        assertThat(e.reasons()).extracting(FraudReason::rule).containsExactly(FraudReason.BLOCK_LIST);
    }

    @Test
    void expiredListEntriesAreIgnored() {
        List<FraudListEntry> lists = List.of(entry(ListType.BLOCK, ListKind.CUSTOMER, "cust-1", NOW),
                entry(ListType.BLOCK, ListKind.BIN, "4111", NOW.plusSeconds(60)));
        FraudEvaluation e = FraudEngine.evaluate(FraudRuleSet.none(1), lists, subject("1"), PaymentHistory.NONE, NOW);
        assertThat(e.decision()).isEqualTo(FraudDecision.ALLOW); // customer entry expired, no BIN supplied
    }

    // ------------------------------------------------------------------ validation

    @Test
    void rulesAreValidatedPerType() {
        assertThatThrownBy(() -> rule(FraudRuleType.VELOCITY_COUNT, 10, "3", null, null))
                .isInstanceOf(DomainException.class).hasMessageContaining("window");
        assertThatThrownBy(() -> rule(FraudRuleType.VELOCITY_COUNT, 10, "2.5", 60, null))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> rule(FraudRuleType.COUNTRY_IN_LIST, 10, null, null, List.of()))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> rule(FraudRuleType.BIN_IN_LIST, 10, null, null, List.of("12ab")))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> rule(FraudRuleType.MODEL_SCORE_ABOVE, 10, "101", null, null))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> rule(FraudRuleType.AMOUNT_ABOVE, 1001, "1", null, null))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> new FraudRule("a", "n", FraudRuleType.UNUSUAL_HOUR, 1, true, null, null, null,
                null, null, 3, 3)).isInstanceOf(DomainException.class);
    }

    @Test
    void irrelevantParametersAreDropped() {
        FraudRule r = new FraudRule("a", "n", FraudRuleType.AMOUNT_ABOVE, 1, true, null, new BigDecimal("5"), 60,
                null, List.of("SA"), 1, 2);
        assertThat(r.windowMinutes()).isNull();
        assertThat(r.values()).isEmpty();
        assertThat(r.startHour()).isNull();
        assertThat(r.mode()).isEqualTo(RuleMode.ACTIVE);
    }

    @Test
    void ruleSetRejectsDuplicateIds() {
        FraudRule a = rule(FraudRuleType.AMOUNT_ABOVE, 1, "1", null, null);
        assertThatThrownBy(() -> set(a, a)).isInstanceOf(DomainException.class);
    }

    @Test
    void listEntriesAreNormalisedAndValidated() {
        assertThat(entry(ListType.BLOCK, ListKind.COUNTRY, " ng ", null).value()).isEqualTo("NG");
        assertThat(entry(ListType.BLOCK, ListKind.EMAIL_DOMAIN, "@Evil.COM", null).value()).isEqualTo("evil.com");
        assertThatThrownBy(() -> entry(ListType.BLOCK, ListKind.COUNTRY, "SAU", null))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> entry(ListType.BLOCK, ListKind.BIN, "12", null)).isInstanceOf(DomainException.class);
    }
}
