package com.payops.aml.application.service;

import com.payops.aml.application.port.input.AmlRuleUseCase;
import com.payops.aml.application.port.output.AmlRuleRepository;
import com.payops.aml.domain.AmlRuleConfig;
import com.payops.aml.domain.AmlRuleType;
import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AmlRuleService implements AmlRuleUseCase {

    private final AmlRuleRepository rules;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    public List<RuleSetting> rules(long organizationId) {
        Map<AmlRuleType, AmlRuleRepository.StoredRule> stored = rules.forOrganization(organizationId);
        List<RuleSetting> result = new ArrayList<>();
        for (AmlRuleType type : AmlRuleType.values()) {
            result.add(setting(type, stored.get(type)));
        }
        return result;
    }

    @Override
    public RuleSetting update(Actor actor, AmlRuleConfig config, RequestContext context) {
        if (config == null) {
            throw new DomainException("AML_RULE_INVALID", "Rule settings are required");
        }
        AmlRuleConfig valid = config.validated();
        Instant now = clock.instant();
        rules.save(actor.organizationId(), valid, actor.email(), now);
        Map<String, String> details = new LinkedHashMap<>();
        details.put("change", "RULE_UPDATED");
        details.put("rule", valid.type().name());
        details.put("enabled", String.valueOf(valid.enabled()));
        if (valid.amountThreshold() != null) {
            details.put("amountThreshold", valid.amountThreshold().toPlainString());
        }
        if (valid.windowHours() != null) {
            details.put("windowHours", String.valueOf(valid.windowHours()));
        }
        if (valid.countThreshold() != null) {
            details.put("countThreshold", String.valueOf(valid.countThreshold()));
        }
        if (valid.dormantDays() != null) {
            details.put("dormantDays", String.valueOf(valid.dormantDays()));
        }
        if (!valid.countries().isEmpty()) {
            details.put("countries", String.join(",", new java.util.TreeSet<>(valid.countries())));
        }
        audit(actor, valid.type(), details, context, now);
        return setting(valid.type(), new AmlRuleRepository.StoredRule(valid, actor.email(), now));
    }

    @Override
    public RuleSetting reset(Actor actor, AmlRuleType type, RequestContext context) {
        if (type == null) {
            throw new DomainException("AML_RULE_INVALID", "A rule type is required");
        }
        rules.delete(actor.organizationId(), type);
        audit(actor, type, Map.of("change", "RULE_RESET", "rule", type.name()), context, clock.instant());
        return setting(type, null);
    }

    private static RuleSetting setting(AmlRuleType type, AmlRuleRepository.StoredRule stored) {
        return stored == null ? new RuleSetting(type.defaults(), type.defaults(), false, null, null)
                : new RuleSetting(stored.config(), type.defaults(), true, stored.updatedBy(), stored.updatedAt());
    }

    private void audit(Actor actor, AmlRuleType type, Map<String, String> details, RequestContext context,
                       Instant now) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.AML_CASE_CHANGED, "AML_RULE", type.name(), AuditOutcome.SUCCESS, context.ipAddress(),
                context.userAgent(), details, now));
    }
}
