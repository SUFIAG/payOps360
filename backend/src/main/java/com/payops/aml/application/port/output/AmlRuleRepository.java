package com.payops.aml.application.port.output;

import com.payops.aml.domain.AmlRuleConfig;
import com.payops.aml.domain.AmlRuleType;

import java.time.Instant;
import java.util.Map;

public interface AmlRuleRepository {

    /** The organisation's saved settings; rules without a row are absent. */
    Map<AmlRuleType, StoredRule> forOrganization(long organizationId);

    void save(long organizationId, AmlRuleConfig config, String updatedBy, Instant updatedAt);

    void delete(long organizationId, AmlRuleType type);

    record StoredRule(AmlRuleConfig config, String updatedBy, Instant updatedAt) {
    }
}
