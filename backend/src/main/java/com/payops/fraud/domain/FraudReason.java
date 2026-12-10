package com.payops.fraud.domain;

/**
 * One reason behind a decision: a rule that fired (with its weight and mode) or a list match.
 *
 * @param rule   the rule's name, or ALLOW_LIST / BLOCK_LIST for list matches
 * @param type   the rule type; null for list matches
 * @param detail human readable explanation, e.g. "5 payments in 60 min (limit 3)"
 */
public record FraudReason(String rule, FraudRuleType type, int weight, RuleMode mode, String detail) {

    public static final String ALLOW_LIST = "ALLOW_LIST";
    public static final String BLOCK_LIST = "BLOCK_LIST";

    /** "name (+weight): detail", with a [shadow] marker for shadow rules. */
    public String summary() {
        String prefix = mode == RuleMode.SHADOW ? "[shadow] " : "";
        String w = type == null ? "" : " (+" + weight + ")";
        return prefix + rule + w + ": " + detail;
    }
}
