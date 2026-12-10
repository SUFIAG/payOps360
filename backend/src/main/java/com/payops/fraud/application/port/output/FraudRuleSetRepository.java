package com.payops.fraud.application.port.output;

import com.payops.fraud.domain.FraudRuleSet;

import java.util.List;
import java.util.Optional;

public interface FraudRuleSetRepository {

    Optional<FraudRuleSet> latest(long organizationId);

    List<FraudRuleSet> history(long organizationId, int limit);

    /** Inserts a new version; a concurrent publish of the same version raises a ConflictException. */
    FraudRuleSet insert(FraudRuleSet ruleSet);
}
