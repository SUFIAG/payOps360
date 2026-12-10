package com.payops.fraud.application.port.input;

import com.payops.fraud.domain.FraudDecision;
import com.payops.fraud.domain.FraudListEntry;
import com.payops.fraud.domain.FraudRule;
import com.payops.fraud.domain.FraudRuleSet;
import com.payops.fraud.domain.FraudThresholds;
import com.payops.fraud.domain.ListKind;
import com.payops.fraud.domain.ListType;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Fraud rule sets (versioned), block/allow lists and backtests. */
public interface FraudRulesUseCase {

    int MAX_BACKTEST_DAYS = 90;

    /** The rule set in force; version 0 with no rules when none was published yet. */
    FraudRuleSet current(long organizationId);

    /** Published versions, newest first. */
    List<FraudRuleSet> history(long organizationId, int limit);

    /** Publishes the draft as the next version. */
    FraudRuleSet publish(Actor actor, Draft draft, RequestContext context);

    List<FraudListEntry> listEntries(long organizationId);

    FraudListEntry addListEntry(Actor actor, NewListEntry entry, RequestContext context);

    void removeListEntry(Actor actor, long id, RequestContext context);

    /**
     * Replays the last {@code days} days of payments against the draft (and against the rule set
     * in force, for comparison) without changing anything. Card BIN and e-mail domain are not
     * stored on payments, so BIN and e-mail rules/lists cannot fire in a backtest.
     */
    BacktestResult backtest(Actor actor, Draft draft, int days);

    record Draft(List<FraudRule> rules, FraudThresholds thresholds, String note) {
    }

    record NewListEntry(ListType listType, ListKind kind, String value, String note, Instant expiresAt) {
    }

    /**
     * @param ruleHits  rule name to number of payments it fired on (draft, ACTIVE and SHADOW)
     * @param truncated true when more payments existed than the backtest limit
     */
    record BacktestResult(int days, Instant from, Instant to, int evaluated, Counts draft, Counts current,
                          Map<String, Integer> ruleHits, List<Sample> samples, boolean truncated) {
    }

    record Counts(int allow, int review, int block) {
    }

    record Sample(String paymentReference, Instant createdAt, String customerRef, java.math.BigDecimal amount,
                  String currency, FraudDecision decision, int score, List<String> reasons) {
    }
}
