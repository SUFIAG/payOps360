package com.payops.routing.adapter.output.persistence;

import com.payops.routing.application.port.output.RoutingRuleRepository;
import com.payops.routing.domain.RoutingRule;
import com.payops.routing.domain.RoutingStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcRoutingRuleRepository implements RoutingRuleRepository {

    private static final String COLUMNS = "id, organization_id, name, priority, enabled, is_default, "
            + "conditions::text AS conditions, strategy, targets::text AS targets, updated_by, updated_at, version";

    private final JdbcTemplate jdbc;
    private final RoutingJson json;

    private RowMapper<RoutingRule> mapper() {
        return (rs, n) -> new RoutingRule(rs.getLong("id"), rs.getLong("organization_id"), rs.getString("name"),
                rs.getInt("priority"), rs.getBoolean("enabled"), rs.getBoolean("is_default"),
                json.conditions(rs.getString("conditions")), RoutingStrategy.valueOf(rs.getString("strategy")),
                json.targets(rs.getString("targets")), rs.getString("updated_by"),
                rs.getTimestamp("updated_at").toInstant(), rs.getLong("version"));
    }

    @Override
    public List<RoutingRule> findAll(long organizationId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM routing_rules WHERE organization_id = ? ORDER BY priority, id",
                mapper(), organizationId);
    }

    @Override
    public Optional<RoutingRule> find(long organizationId, long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM routing_rules WHERE organization_id = ? AND id = ?",
                mapper(), organizationId, id).stream().findFirst();
    }

    @Override
    public RoutingRule insert(RoutingRule rule, String actor) {
        Long id = jdbc.queryForObject("""
                INSERT INTO routing_rules (organization_id, name, priority, enabled, is_default, conditions, strategy,
                                           targets, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, CAST(? AS jsonb), ?, ?)
                RETURNING id
                """, Long.class, rule.organizationId(), rule.name(), rule.priority(), rule.enabled(),
                rule.defaultRule(), json.conditions(rule.conditions()), rule.strategy().name(),
                json.targets(rule.targets()), actor, actor);
        return find(rule.organizationId(), id).orElseThrow();
    }

    @Override
    public Optional<RoutingRule> update(RoutingRule rule, String actor) {
        int rows = jdbc.update("""
                UPDATE routing_rules SET name = ?, priority = ?, enabled = ?, is_default = ?,
                       conditions = CAST(? AS jsonb), strategy = ?, targets = CAST(? AS jsonb), updated_by = ?,
                       updated_at = now(), version = version + 1
                WHERE organization_id = ? AND id = ? AND version = ?
                """, rule.name(), rule.priority(), rule.enabled(), rule.defaultRule(),
                json.conditions(rule.conditions()), rule.strategy().name(), json.targets(rule.targets()), actor,
                rule.organizationId(), rule.id(), rule.version());
        return rows == 1 ? find(rule.organizationId(), rule.id()) : Optional.empty();
    }

    @Override
    public boolean delete(long organizationId, long id) {
        return jdbc.update("DELETE FROM routing_rules WHERE organization_id = ? AND id = ?", organizationId, id) == 1;
    }

    @Override
    public void updatePriorities(long organizationId, Map<Long, Integer> priorities, String actor) {
        priorities.forEach((id, priority) -> jdbc.update("""
                UPDATE routing_rules SET priority = ?, updated_by = ?, updated_at = now(), version = version + 1
                WHERE organization_id = ? AND id = ? AND priority <> ?
                """, priority, actor, organizationId, id, priority));
    }
}
