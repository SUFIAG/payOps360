package com.payops.audit.adapter.output.persistence;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.payops.audit.application.port.output.AuditRepository;
import com.payops.audit.application.port.output.AuditSealer;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.audit.domain.StoredAuditEntry;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

/**
 * Append-only JDBC adapter. A transaction-scoped advisory lock per tenant
 * serialises appends so the hash chain cannot fork under concurrency.
 * Each append also increments {@code payops.audit.events{action,outcome}}, which the
 * security alerts (failed logins, enumeration attempts, token reuse) are built on.
 */
@Repository
public class JdbcAuditRepository implements AuditRepository {

    /**
     * Series that CloudWatch alarms and the dashboard read. They are registered at zero on
     * start-up, so they exist before the first event and the first event is never the
     * baseline the metrics pipeline discards.
     */
    static final List<Map.Entry<AuditAction, AuditOutcome>> ALERTED = List.of(
            Map.entry(AuditAction.LOGIN_FAILED, AuditOutcome.FAILURE),
            Map.entry(AuditAction.EMAIL_UNAVAILABLE, AuditOutcome.FAILURE),
            Map.entry(AuditAction.TOKEN_REUSE_DETECTED, AuditOutcome.DENIED));

    private static final long GLOBAL_CHAIN = 0L;
    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meters;

    public JdbcAuditRepository(JdbcTemplate jdbc, ObjectMapper objectMapper, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.meters = meters;
        ALERTED.forEach(series -> counter(series.getKey(), series.getValue()));
    }

    private Counter counter(AuditAction action, AuditOutcome outcome) {
        return Counter.builder("payops.audit.events")
                .description("Audit entries written, by action and outcome")
                .tag("action", action.name())
                .tag("outcome", outcome.name())
                .register(meters);
    }

    @Override
    public void appendChained(AuditEntry entry, AuditSealer sealer) {
        long chainKey = entry.organizationId() == null ? GLOBAL_CHAIN : entry.organizationId();
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(?, ?)", Object.class, 360360, (int) chainKey);
        List<String> previous = jdbc.queryForList(
                "SELECT entry_hash FROM audit_logs WHERE organization_id IS NOT DISTINCT FROM ? ORDER BY id DESC LIMIT 1",
                String.class, entry.organizationId());
        String previousHash = previous.isEmpty() ? null : previous.get(0);
        AuditSealer.Seal seal = sealer.seal(entry.canonical(previousHash));
        jdbc.update("""
                INSERT INTO audit_logs (organization_id, actor_user_id, actor_email, action, resource_type, resource_id,
                                        outcome, ip_address, user_agent, details, previous_hash, entry_hash,
                                        hash_algorithm, key_id, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?)
                """,
                entry.organizationId(), entry.actorUserId(), entry.actorEmail(), entry.action().name(),
                entry.resourceType(), entry.resourceId(), entry.outcome().name(), entry.ipAddress(),
                entry.userAgent(), toJson(entry.details()), previousHash, seal.value(),
                seal.algorithm(), seal.keyId(), Timestamp.from(entry.occurredAt()));
        counter(entry.action(), entry.outcome()).increment();
    }

    @Override
    public PageResult<StoredAuditEntry> search(long organizationId, String action, PageQuery page) {
        String filter = action == null ? "" : " AND action = ?";
        Object[] countArgs = action == null ? new Object[]{organizationId} : new Object[]{organizationId, action};
        Long total = jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE organization_id = ?" + filter,
                Long.class, countArgs);
        Object[] args = action == null
                ? new Object[]{organizationId, page.size(), (long) page.page() * page.size()}
                : new Object[]{organizationId, action, page.size(), (long) page.page() * page.size()};
        List<StoredAuditEntry> items = jdbc.query(
                "SELECT * FROM audit_logs WHERE organization_id = ?" + filter + " ORDER BY id DESC LIMIT ? OFFSET ?",
                rowMapper(), args);
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public List<StoredAuditEntry> chronological(long organizationId, long afterId, int limit) {
        return jdbc.query("SELECT * FROM audit_logs WHERE organization_id = ? AND id > ? ORDER BY id LIMIT ?",
                rowMapper(), organizationId, afterId, limit);
    }

    @Override
    public List<ChainHead> chainHeads() {
        // One index probe per tenant (ix_audit_org_id) instead of a scan of the whole table.
        return jdbc.query("""
                SELECT o.id AS organization_id, h.id, h.entry_hash
                FROM organizations o
                CROSS JOIN LATERAL (SELECT a.id, a.entry_hash FROM audit_logs a
                                    WHERE a.organization_id = o.id ORDER BY a.id DESC LIMIT 1) h
                ORDER BY o.id
                """, (rs, rowNum) -> new ChainHead(rs.getLong("organization_id"), rs.getLong("id"),
                rs.getString("entry_hash")));
    }

    private RowMapper<StoredAuditEntry> rowMapper() {
        return (rs, rowNum) -> new StoredAuditEntry(
                rs.getLong("id"),
                new AuditEntry(
                        (Long) rs.getObject("organization_id"),
                        (Long) rs.getObject("actor_user_id"),
                        rs.getString("actor_email"),
                        AuditAction.valueOf(rs.getString("action")),
                        rs.getString("resource_type"),
                        rs.getString("resource_id"),
                        AuditOutcome.valueOf(rs.getString("outcome")),
                        rs.getString("ip_address"),
                        rs.getString("user_agent"),
                        fromJson(rs.getString("details")),
                        rs.getTimestamp("occurred_at").toInstant()),
                rs.getString("previous_hash"),
                rs.getString("entry_hash"),
                rs.getString("hash_algorithm"),
                rs.getString("key_id"));
    }

    private String toJson(Map<String, String> details) {
        try {
            return objectMapper.writeValueAsString(details);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> fromJson(String json) {
        if (json == null) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }
}
