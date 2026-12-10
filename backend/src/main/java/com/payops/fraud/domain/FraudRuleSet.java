package com.payops.fraud.domain;

import com.payops.shared.domain.DomainException;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * An immutable version of an organisation's fraud rules and thresholds. Editing never changes
 * a version: it publishes the next one, so every payment can name the version that judged it.
 */
public record FraudRuleSet(long organizationId, int version, List<FraudRule> rules, FraudThresholds thresholds,
                           String note, String createdBy, Instant createdAt) {

    public static final int MAX_RULES = 100;

    public FraudRuleSet {
        rules = List.copyOf(rules == null ? List.of() : rules);
        if (rules.size() > MAX_RULES) {
            throw new DomainException("INVALID_RULE", "A rule set can hold at most " + MAX_RULES + " rules");
        }
        Set<String> ids = new HashSet<>();
        for (FraudRule rule : rules) {
            if (!ids.add(rule.id())) {
                throw new DomainException("INVALID_RULE", "Duplicate rule id '" + rule.id() + "'");
            }
        }
        thresholds = thresholds == null ? FraudThresholds.DEFAULT : thresholds;
        note = note == null || note.isBlank() ? null : note.trim();
    }

    /** What applies before an organisation publishes its first version: no rules, default thresholds. */
    public static FraudRuleSet none(long organizationId) {
        return new FraudRuleSet(organizationId, 0, List.of(), FraudThresholds.DEFAULT, null, "system", null);
    }

    public boolean isPublished() {
        return version > 0;
    }

    public FraudRuleSet asVersion(int newVersion, String author, Instant at) {
        return new FraudRuleSet(organizationId, newVersion, rules, thresholds, note, author, at);
    }
}
