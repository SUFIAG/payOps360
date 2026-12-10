package com.payops.aml.adapter.output.persistence;

import com.payops.aml.application.port.output.AmlRuleRepository;
import com.payops.aml.domain.AmlRuleConfig;
import com.payops.aml.domain.AmlRuleType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
class JdbcAmlRuleRepository implements AmlRuleRepository {

    private final JdbcTemplate jdbc;

    @Override
    public Map<AmlRuleType, StoredRule> forOrganization(long organizationId) {
        Map<AmlRuleType, StoredRule> result = new EnumMap<>(AmlRuleType.class);
        jdbc.query("SELECT * FROM aml_rules WHERE organization_id = ?", rs -> {
            AmlRuleType type = AmlRuleType.valueOf(rs.getString("rule_type"));
            Array countries = rs.getArray("countries");
            Integer window = (Integer) rs.getObject("window_hours");
            Integer count = (Integer) rs.getObject("count_threshold");
            Integer days = (Integer) rs.getObject("dormant_days");
            AmlRuleConfig config = new AmlRuleConfig(type, rs.getBoolean("enabled"), rs.getBigDecimal("amount_threshold"),
                    window, count, days,
                    countries == null ? Set.of() : Set.copyOf(Arrays.asList((String[]) countries.getArray())));
            result.put(type, new StoredRule(config, rs.getString("updated_by"), rs.getTimestamp("updated_at").toInstant()));
        }, organizationId);
        return result;
    }

    @Override
    public void save(long organizationId, AmlRuleConfig c, String updatedBy, Instant updatedAt) {
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO aml_rules (organization_id, rule_type, enabled, amount_threshold, window_hours,
                                           count_threshold, dormant_days, countries, updated_by, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (organization_id, rule_type) DO UPDATE SET enabled = EXCLUDED.enabled,
                        amount_threshold = EXCLUDED.amount_threshold, window_hours = EXCLUDED.window_hours,
                        count_threshold = EXCLUDED.count_threshold, dormant_days = EXCLUDED.dormant_days,
                        countries = EXCLUDED.countries, updated_by = EXCLUDED.updated_by,
                        updated_at = EXCLUDED.updated_at
                    """);
            ps.setLong(1, organizationId);
            ps.setString(2, c.type().name());
            ps.setBoolean(3, c.enabled());
            ps.setBigDecimal(4, c.amountThreshold());
            setInt(ps, 5, c.windowHours());
            setInt(ps, 6, c.countThreshold());
            setInt(ps, 7, c.dormantDays());
            ps.setArray(8, con.createArrayOf("text", c.countries().stream().sorted().toArray()));
            ps.setString(9, updatedBy);
            ps.setTimestamp(10, Timestamp.from(updatedAt));
            return ps;
        });
    }

    @Override
    public void delete(long organizationId, AmlRuleType type) {
        jdbc.update("DELETE FROM aml_rules WHERE organization_id = ? AND rule_type = ?", organizationId, type.name());
    }

    private static void setInt(java.sql.PreparedStatement ps, int index, Integer value) throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }
}
