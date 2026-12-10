package com.payops.fraud.domain;

/** ACTIVE rules count towards the decision; SHADOW rules are evaluated and logged but never enforced. */
public enum RuleMode {
    ACTIVE, SHADOW
}
