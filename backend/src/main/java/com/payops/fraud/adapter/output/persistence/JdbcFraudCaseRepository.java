package com.payops.fraud.adapter.output.persistence;

import com.payops.fraud.application.port.input.FraudReviewUseCase.CaseFilter;
import com.payops.fraud.application.port.output.FraudCaseRepository;
import com.payops.fraud.domain.CaseStatus;
import com.payops.fraud.domain.FraudCase;
import com.payops.fraud.domain.FraudDecision;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcFraudCaseRepository implements FraudCaseRepository {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    private final RowMapper<FraudCase> mapper = (rs, n) -> new FraudCase(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getString("payment_reference"),
            FraudDecision.valueOf(rs.getString("decision")), CaseStatus.valueOf(rs.getString("status")),
            rs.getInt("score"), (Integer) rs.getObject("rule_set_version"), read(rs.getString("reasons")),
            rs.getBigDecimal("amount"), rs.getString("currency"), rs.getString("customer_ref"),
            rs.getString("country"), rs.getString("reviewed_by"), rs.getString("review_note"),
            rs.getTimestamp("reviewed_at") == null ? null : rs.getTimestamp("reviewed_at").toInstant(),
            rs.getTimestamp("created_at").toInstant());

    @Override
    public FraudCase insert(FraudCase c) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO fraud_cases (organization_id, payment_reference, decision, status, score,
                                             rule_set_version, reasons, amount, currency, customer_ref, country,
                                             created_at)
                    VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?)
                    """, new String[]{"id"});
            ps.setLong(1, c.organizationId());
            ps.setString(2, c.paymentReference());
            ps.setString(3, c.decision().name());
            ps.setString(4, c.status().name());
            ps.setInt(5, c.score());
            ps.setObject(6, c.ruleSetVersion());
            ps.setString(7, write(c.reasons()));
            ps.setBigDecimal(8, c.amount());
            ps.setString(9, c.currency());
            ps.setString(10, c.customerRef());
            ps.setString(11, c.country());
            ps.setTimestamp(12, Timestamp.from(c.createdAt()));
            return ps;
        }, keys);
        long id = Objects.requireNonNull(keys.getKey()).longValue();
        return new FraudCase(id, c.organizationId(), c.paymentReference(), c.decision(), c.status(), c.score(),
                c.ruleSetVersion(), c.reasons(), c.amount(), c.currency(), c.customerRef(), c.country(), null, null,
                null, c.createdAt());
    }

    @Override
    public Optional<FraudCase> find(long organizationId, long id) {
        return jdbc.query("SELECT * FROM fraud_cases WHERE organization_id = ? AND id = ?", mapper, organizationId, id)
                .stream().findFirst();
    }

    @Override
    public PageResult<FraudCase> search(long organizationId, CaseFilter filter, PageQuery page) {
        StringBuilder where = new StringBuilder(" WHERE organization_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(organizationId);
        if (filter.status() != null) {
            where.append(" AND status = ?");
            args.add(filter.status().name());
        }
        if (filter.decision() != null) {
            where.append(" AND decision = ?");
            args.add(filter.decision().name());
        }
        if (filter.paymentReference() != null && !filter.paymentReference().isBlank()) {
            where.append(" AND payment_reference = ?");
            args.add(filter.paymentReference().trim());
        }
        if (filter.customerRef() != null && !filter.customerRef().isBlank()) {
            where.append(" AND customer_ref = ?");
            args.add(filter.customerRef().trim());
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM fraud_cases" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(page.size());
        pageArgs.add((long) page.page() * page.size());
        List<FraudCase> items = jdbc.query("SELECT * FROM fraud_cases" + where
                + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", mapper, pageArgs.toArray());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public boolean decide(long organizationId, long id, CaseStatus status, String reviewer, String note, Instant at) {
        return jdbc.update("""
                UPDATE fraud_cases SET status = ?, reviewed_by = ?, review_note = ?, reviewed_at = ?
                WHERE organization_id = ? AND id = ? AND status = 'PENDING'
                """, status.name(), reviewer, note, Timestamp.from(at), organizationId, id) == 1;
    }

    private String write(List<String> reasons) {
        try {
            return objectMapper.writeValueAsString(reasons);
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot serialise fraud reasons", e);
        }
    }

    private List<String> read(String json) {
        try {
            return objectMapper.readValue(json == null ? "[]" : json, STRINGS);
        } catch (JacksonException e) {
            return List.of();
        }
    }
}
