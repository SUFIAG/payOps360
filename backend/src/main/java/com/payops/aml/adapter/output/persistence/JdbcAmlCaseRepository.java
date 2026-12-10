package com.payops.aml.adapter.output.persistence;

import com.payops.aml.application.port.input.AmlCaseUseCase.CaseFilter;
import com.payops.aml.application.port.input.AmlCaseUseCase.CaseSummary;
import com.payops.aml.application.port.input.AmlCaseUseCase.Kpis;
import com.payops.aml.application.port.output.AmlCaseRepository;
import com.payops.aml.domain.AmlAlert;
import com.payops.aml.domain.AmlCase;
import com.payops.aml.domain.AmlCaseEvent;
import com.payops.aml.domain.AmlCaseStatus;
import com.payops.aml.domain.AmlRuleType;
import com.payops.aml.domain.CustomerHistory.PriorAlert;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import com.payops.shared.domain.Severity;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
class JdbcAmlCaseRepository implements AmlCaseRepository {

    private static final String ACTIVE = "('OPEN', 'INVESTIGATING', 'ESCALATED')";
    private static final TypeReference<Map<String, String>> FACTS = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    JdbcAmlCaseRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private static final RowMapper<AmlCase> CASE = (rs, n) -> new AmlCase(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getString("reference"), rs.getString("customer_ref"),
            AmlCaseStatus.valueOf(rs.getString("status")), Severity.valueOf(rs.getString("severity")),
            nullableLong(rs, "assignee_user_id"), rs.getString("assignee_email"), instant(rs, "sla_due_at"),
            nullableLong(rs, "escalated_by"), rs.getString("escalated_by_email"), instant(rs, "escalated_at"),
            rs.getString("str_reference"), instant(rs, "str_filed_at"), nullableLong(rs, "closed_by"),
            rs.getString("closed_by_email"), instant(rs, "closed_at"), instant(rs, "created_at"),
            instant(rs, "updated_at"), rs.getLong("version"));

    private static final RowMapper<AmlCaseEvent> EVENT = (rs, n) -> new AmlCaseEvent(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getLong("case_id"), AmlCaseEvent.Type.valueOf(rs.getString("event_type")),
            status(rs.getString("from_status")), status(rs.getString("to_status")), rs.getString("note"),
            nullableLong(rs, "actor_user_id"), rs.getString("actor_email"), instant(rs, "created_at"));

    private AmlAlert alert(ResultSet rs) throws SQLException {
        Array related = rs.getArray("related_references");
        String facts = rs.getString("facts");
        return new AmlAlert(rs.getLong("id"), rs.getLong("organization_id"), rs.getLong("case_id"),
                rs.getString("payment_reference"), rs.getString("customer_ref"),
                AmlRuleType.valueOf(rs.getString("rule_type")), Severity.valueOf(rs.getString("severity")),
                rs.getString("reason"), related == null ? List.of() : Arrays.asList((String[]) related.getArray()),
                facts == null ? Map.of() : json.readValue(facts, FACTS), rs.getBigDecimal("amount_sar"),
                instant(rs, "observed_at"), instant(rs, "created_at"));
    }

    @Override
    public void lockCustomer(long organizationId, String customerRef) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
                "aml:" + organizationId + ":" + customerRef);
    }

    @Override
    public Optional<AmlCase> findActive(long organizationId, String customerRef) {
        return jdbc.query("SELECT * FROM aml_cases WHERE organization_id = ? AND customer_ref = ? AND status IN "
                + ACTIVE + " FOR UPDATE", CASE, organizationId, customerRef).stream().findFirst();
    }

    @Override
    public Optional<AmlCase> findById(long organizationId, long id) {
        return jdbc.query("SELECT * FROM aml_cases WHERE organization_id = ? AND id = ?", CASE, organizationId, id)
                .stream().findFirst();
    }

    @Override
    public AmlCase insert(AmlCase c) {
        Long id = jdbc.queryForObject("""
                INSERT INTO aml_cases (organization_id, reference, customer_ref, status, severity, assignee_user_id,
                                       assignee_email, sla_due_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, c.organizationId(), c.reference(), c.customerRef(), c.status().name(),
                c.severity().name(), c.assigneeUserId(), c.assigneeEmail(), ts(c.slaDueAt()), ts(c.createdAt()),
                ts(c.updatedAt()));
        return findById(c.organizationId(), id).orElseThrow();
    }

    @Override
    public AmlCase update(AmlCase c) {
        int rows = jdbc.update("""
                UPDATE aml_cases SET status = ?, assignee_user_id = ?, assignee_email = ?, sla_due_at = ?,
                                     escalated_by = ?, escalated_by_email = ?, escalated_at = ?, str_reference = ?,
                                     str_filed_at = ?, closed_by = ?, closed_by_email = ?, closed_at = ?,
                                     updated_at = ?, version = version + 1
                WHERE organization_id = ? AND id = ? AND version = ?
                """, c.status().name(), c.assigneeUserId(), c.assigneeEmail(), ts(c.slaDueAt()), c.escalatedBy(),
                c.escalatedByEmail(), ts(c.escalatedAt()), c.strReference(), ts(c.strFiledAt()), c.closedBy(),
                c.closedByEmail(), ts(c.closedAt()), ts(c.updatedAt()), c.organizationId(), c.id(), c.version());
        if (rows != 1) {
            throw new OptimisticLockingFailureException("AML case " + c.id() + " was modified concurrently");
        }
        return findById(c.organizationId(), c.id()).orElseThrow();
    }

    @Override
    public void updateSeverity(AmlCase c) {
        jdbc.update("UPDATE aml_cases SET severity = ?, sla_due_at = LEAST(sla_due_at, ?) WHERE organization_id = ? "
                + "AND id = ?", c.severity().name(), ts(c.slaDueAt()), c.organizationId(), c.id());
    }

    @Override
    public Optional<AmlAlert> insertAlert(AmlAlert a) {
        String facts = json.writeValueAsString(a.facts());
        List<AmlAlert> rows = jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO aml_alerts (organization_id, case_id, payment_reference, customer_ref, rule_type, severity,
                                            reason, related_references, facts, amount_sar, observed_at, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
                    ON CONFLICT (organization_id, payment_reference, rule_type) DO NOTHING
                    RETURNING *
                    """);
            ps.setLong(1, a.organizationId());
            ps.setLong(2, a.caseId());
            ps.setString(3, a.paymentReference());
            ps.setString(4, a.customerRef());
            ps.setString(5, a.rule().name());
            ps.setString(6, a.severity().name());
            ps.setString(7, a.reason());
            ps.setArray(8, con.createArrayOf("text", a.relatedReferences().toArray()));
            ps.setString(9, facts);
            ps.setBigDecimal(10, a.amountSar());
            ps.setTimestamp(11, ts(a.observedAt()));
            ps.setTimestamp(12, ts(a.createdAt()));
            return ps;
        }, (rs, n) -> alert(rs));
        return rows.stream().findFirst();
    }

    @Override
    public boolean alertExists(long organizationId, String paymentReference, String rule) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM aml_alerts WHERE organization_id = ? "
                + "AND payment_reference = ? AND rule_type = ?)", Boolean.class, organizationId, paymentReference, rule);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public List<AmlAlert> alerts(long organizationId, long caseId) {
        return jdbc.query("SELECT * FROM aml_alerts WHERE organization_id = ? AND case_id = ? ORDER BY observed_at, id",
                (rs, n) -> alert(rs), organizationId, caseId);
    }

    @Override
    public List<PriorAlert> priorAlerts(long organizationId, String customerRef, Instant from) {
        return jdbc.query("SELECT rule_type, payment_reference, observed_at FROM aml_alerts WHERE organization_id = ? "
                        + "AND customer_ref = ? AND observed_at >= ? ORDER BY observed_at LIMIT 1000",
                (rs, n) -> new PriorAlert(AmlRuleType.valueOf(rs.getString("rule_type")),
                        rs.getString("payment_reference"), instant(rs, "observed_at")),
                organizationId, customerRef, ts(from));
    }

    @Override
    public void insertEvent(AmlCaseEvent e) {
        jdbc.update("""
                INSERT INTO aml_case_events (organization_id, case_id, event_type, from_status, to_status, note,
                                             actor_user_id, actor_email, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, e.organizationId(), e.caseId(), e.type().name(), e.fromStatus() == null ? null : e.fromStatus().name(),
                e.toStatus() == null ? null : e.toStatus().name(), e.note(), e.actorUserId(), e.actorEmail(),
                ts(e.createdAt()));
    }

    @Override
    public List<AmlCaseEvent> events(long organizationId, long caseId) {
        return jdbc.query("SELECT * FROM aml_case_events WHERE organization_id = ? AND case_id = ? ORDER BY id",
                EVENT, organizationId, caseId);
    }

    @Override
    public PageResult<CaseSummary> search(long organizationId, CaseFilter filter, PageQuery page, Instant now) {
        StringBuilder where = new StringBuilder(" WHERE c.organization_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(organizationId);
        if (filter != null) {
            if (filter.status() != null) {
                where.append(" AND c.status = ?");
                args.add(filter.status().name());
            }
            if (filter.severity() != null) {
                where.append(" AND c.severity = ?");
                args.add(filter.severity().name());
            }
            if (filter.customerRef() != null && !filter.customerRef().isBlank()) {
                where.append(" AND c.customer_ref ILIKE ? ESCAPE '\\'");
                args.add("%" + filter.customerRef().trim().replace("\\", "\\\\").replace("%", "\\%")
                        .replace("_", "\\_") + "%");
            }
            if (Boolean.TRUE.equals(filter.assignedToMe()) && filter.actorUserId() != null) {
                where.append(" AND c.assignee_user_id = ?");
                args.add(filter.actorUserId());
            }
            if (filter.overdue()) {
                where.append(" AND c.status IN " + ACTIVE + " AND c.sla_due_at < ?");
                args.add(ts(now));
            }
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM aml_cases c" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(page.size());
        pageArgs.add((long) page.page() * page.size());
        List<CaseSummary> items = jdbc.query("""
                SELECT c.*, s.alert_count, s.rules, s.last_alert_at
                FROM aml_cases c
                LEFT JOIN LATERAL (SELECT count(*) AS alert_count, array_agg(DISTINCT a.rule_type) AS rules,
                                          max(a.observed_at) AS last_alert_at
                                   FROM aml_alerts a WHERE a.case_id = c.id) s ON TRUE
                """ + where + " " + """
                 ORDER BY CASE WHEN c.status IN ('OPEN', 'INVESTIGATING', 'ESCALATED') THEN 0 ELSE 1 END,
                          CASE WHEN c.status IN ('OPEN', 'INVESTIGATING', 'ESCALATED') THEN c.sla_due_at END,
                          c.updated_at DESC, c.id DESC
                 LIMIT ? OFFSET ?""", (rs, n) -> {
            AmlCase c = CASE.mapRow(rs, n);
            Array rules = rs.getArray("rules");
            return new CaseSummary(c, rs.getInt("alert_count"),
                    rules == null ? List.of() : Arrays.stream((String[]) rules.getArray()).filter(r -> r != null).toList(),
                    instant(rs, "last_alert_at"), c.overdue(now));
        }, pageArgs.toArray());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public Kpis kpis(long organizationId, Instant now) {
        Timestamp monthAgo = ts(now.minus(Duration.ofDays(30)));
        Kpis cases = jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE status = 'OPEN') AS open,
                       count(*) FILTER (WHERE status = 'INVESTIGATING') AS investigating,
                       count(*) FILTER (WHERE status = 'ESCALATED') AS escalated,
                       count(*) FILTER (WHERE status IN ('OPEN', 'INVESTIGATING', 'ESCALATED') AND sla_due_at < ?) AS overdue,
                       count(*) FILTER (WHERE status = 'REPORTED' AND closed_at >= ?) AS reported,
                       count(*) FILTER (WHERE status = 'CLOSED_FALSE_POSITIVE' AND closed_at >= ?) AS false_positive
                FROM aml_cases WHERE organization_id = ?
                """, (rs, n) -> new Kpis(rs.getLong("open"), rs.getLong("investigating"), rs.getLong("escalated"),
                rs.getLong("overdue"), rs.getLong("reported"), rs.getLong("false_positive"), 0),
                ts(now), monthAgo, monthAgo, organizationId);
        Long alerts = jdbc.queryForObject("SELECT count(*) FROM aml_alerts WHERE organization_id = ? AND created_at >= ?",
                Long.class, organizationId, ts(now.minus(Duration.ofDays(7))));
        return new Kpis(cases.open(), cases.investigating(), cases.escalated(), cases.overdue(),
                cases.reportedLast30Days(), cases.closedFalsePositiveLast30Days(), alerts == null ? 0 : alerts);
    }

    private static AmlCaseStatus status(String value) {
        return value == null ? null : AmlCaseStatus.valueOf(value);
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Timestamp ts(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }
}
