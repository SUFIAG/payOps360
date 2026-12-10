package com.payops.routing.adapter.output.persistence;

import com.payops.routing.application.port.output.RoutingDecisionRepository;
import com.payops.routing.domain.AttemptOutcome;
import com.payops.routing.domain.RoutingAttempt;
import com.payops.routing.domain.RoutingDecision;
import com.payops.routing.domain.RoutingStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcRoutingDecisionRepository implements RoutingDecisionRepository {

    private final JdbcTemplate jdbc;
    private final RoutingJson json;

    @Override
    public long save(RoutingDecision d) {
        Long id = jdbc.queryForObject("""
                INSERT INTO routing_decisions (organization_id, payment_reference, rule_id, rule_name, strategy,
                                               chosen_provider, failed_over, candidates, reasons, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?)
                RETURNING id
                """, Long.class, d.organizationId(), d.paymentReference(), d.ruleId(), d.ruleName(),
                d.strategy().name(), d.chosenProvider(), d.failedOver(), json.candidates(d.candidates()),
                json.strings(d.reasons()), Timestamp.from(d.createdAt()));
        jdbc.batchUpdate("""
                INSERT INTO routing_attempts (organization_id, decision_id, attempt_no, provider_code, outcome,
                                              failure_code, reason, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, d.attempts(), d.attempts().size(), (ps, a) -> {
            ps.setLong(1, d.organizationId());
            ps.setLong(2, id);
            ps.setInt(3, a.attemptNo());
            ps.setString(4, a.providerCode());
            ps.setString(5, a.outcome().name());
            ps.setString(6, a.failureCode());
            ps.setString(7, truncate(a.reason(), 200));
            ps.setTimestamp(8, Timestamp.from(a.at()));
        });
        return id;
    }

    @Override
    public void attachPayment(long organizationId, long decisionId, String paymentReference) {
        jdbc.update("UPDATE routing_decisions SET payment_reference = ? WHERE organization_id = ? AND id = ?",
                paymentReference, organizationId, decisionId);
    }

    @Override
    public Optional<RoutingDecision> findLatestByPayment(long organizationId, String paymentReference) {
        return jdbc.query("""
                SELECT id, organization_id, payment_reference, rule_id, rule_name, strategy, chosen_provider,
                       failed_over, candidates::text AS candidates, reasons::text AS reasons, created_at
                FROM routing_decisions WHERE organization_id = ? AND payment_reference = ?
                ORDER BY created_at DESC, id DESC LIMIT 1
                """, (rs, n) -> {
            long id = rs.getLong("id");
            long ruleId = rs.getLong("rule_id");
            Long rule = rs.wasNull() ? null : ruleId;
            return new RoutingDecision(id, rs.getLong("organization_id"), rs.getString("payment_reference"), rule,
                    rs.getString("rule_name"), RoutingStrategy.valueOf(rs.getString("strategy")),
                    rs.getString("chosen_provider"), rs.getBoolean("failed_over"),
                    json.candidates(rs.getString("candidates")), json.strings(rs.getString("reasons")),
                    attempts(organizationId, id), rs.getTimestamp("created_at").toInstant());
        }, organizationId, paymentReference).stream().findFirst();
    }

    private List<RoutingAttempt> attempts(long organizationId, long decisionId) {
        return jdbc.query("""
                SELECT attempt_no, provider_code, outcome, failure_code, reason, created_at FROM routing_attempts
                WHERE organization_id = ? AND decision_id = ? ORDER BY attempt_no
                """, (rs, n) -> new RoutingAttempt(rs.getInt("attempt_no"), rs.getString("provider_code"),
                AttemptOutcome.valueOf(rs.getString("outcome")), rs.getString("failure_code"), rs.getString("reason"),
                rs.getTimestamp("created_at").toInstant()), organizationId, decisionId);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
