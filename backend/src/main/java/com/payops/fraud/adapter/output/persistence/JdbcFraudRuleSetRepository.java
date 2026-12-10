package com.payops.fraud.adapter.output.persistence;

import com.payops.fraud.application.port.output.FraudRuleSetRepository;
import com.payops.fraud.domain.FraudRule;
import com.payops.fraud.domain.FraudRuleSet;
import com.payops.fraud.domain.FraudThresholds;
import com.payops.shared.domain.ConflictException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcFraudRuleSetRepository implements FraudRuleSetRepository {

    private static final TypeReference<List<FraudRule>> RULES = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    private final RowMapper<FraudRuleSet> mapper = (rs, n) -> new FraudRuleSet(rs.getLong("organization_id"),
            rs.getInt("version"), readRules(rs.getString("rules")),
            new FraudThresholds(rs.getInt("review_threshold"), rs.getInt("block_threshold")), rs.getString("note"),
            rs.getString("created_by"), rs.getTimestamp("created_at").toInstant());

    @Override
    public Optional<FraudRuleSet> latest(long organizationId) {
        return jdbc.query("""
                SELECT * FROM fraud_rule_sets WHERE organization_id = ? ORDER BY version DESC LIMIT 1
                """, mapper, organizationId).stream().findFirst();
    }

    @Override
    public List<FraudRuleSet> history(long organizationId, int limit) {
        return jdbc.query("""
                SELECT * FROM fraud_rule_sets WHERE organization_id = ? ORDER BY version DESC LIMIT ?
                """, mapper, organizationId, limit);
    }

    @Override
    public FraudRuleSet insert(FraudRuleSet ruleSet) {
        try {
            jdbc.update("""
                    INSERT INTO fraud_rule_sets (organization_id, version, rules, review_threshold, block_threshold,
                                                 note, created_by, created_at)
                    VALUES (?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?)
                    """, ruleSet.organizationId(), ruleSet.version(), writeRules(ruleSet.rules()),
                    ruleSet.thresholds().reviewAt(), ruleSet.thresholds().blockAt(), ruleSet.note(),
                    ruleSet.createdBy(), Timestamp.from(ruleSet.createdAt()));
        } catch (DuplicateKeyException e) {
            throw new ConflictException("RULE_SET_CONFLICT",
                    "Another user published a new version at the same time. Reload and retry.");
        }
        return ruleSet;
    }

    private String writeRules(List<FraudRule> rules) {
        try {
            return objectMapper.writeValueAsString(rules);
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot serialise fraud rules", e);
        }
    }

    private List<FraudRule> readRules(String json) {
        try {
            return objectMapper.readValue(json == null ? "[]" : json, RULES);
        } catch (JacksonException e) {
            throw new IllegalStateException("Stored fraud rules are unreadable", e);
        }
    }
}
