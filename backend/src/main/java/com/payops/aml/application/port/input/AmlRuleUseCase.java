package com.payops.aml.application.port.input;

import com.payops.aml.domain.AmlRuleConfig;
import com.payops.aml.domain.AmlRuleType;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;

/** Per-organisation AML rule settings. */
public interface AmlRuleUseCase {

    /** Every rule, with the organisation's settings or the built-in defaults. */
    List<RuleSetting> rules(long organizationId);

    /**
     * Saves one rule's settings. Audited as AML_CASE_CHANGED (resource AML_RULE).
     *
     * @throws com.payops.shared.domain.DomainException AML_RULE_INVALID
     */
    RuleSetting update(Actor actor, AmlRuleConfig config, RequestContext context);

    /** Drops the organisation's settings for the rule, so the defaults apply again. */
    RuleSetting reset(Actor actor, AmlRuleType type, RequestContext context);

    /**
     * @param custom    false when the built-in defaults apply
     * @param updatedBy who saved the settings, null for defaults
     */
    record RuleSetting(AmlRuleConfig config, AmlRuleConfig defaults, boolean custom, String updatedBy,
                       Instant updatedAt) {
    }
}
