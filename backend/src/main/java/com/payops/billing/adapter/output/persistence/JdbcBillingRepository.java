package com.payops.billing.adapter.output.persistence;

import com.payops.billing.application.port.output.BillingRepository;
import com.payops.billing.domain.Plan;
import com.payops.billing.domain.Statement;
import com.payops.billing.domain.Subscription;
import com.payops.billing.domain.Usage;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcBillingRepository implements BillingRepository {

    private static final TypeReference<List<Statement.Line>> LINES = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    private static final RowMapper<Plan> PLAN = (rs, n) -> new Plan(rs.getString("code"), rs.getInt("display_order"),
            rs.getLong("monthly_price_halalas"), rs.getString("currency"), nullableLong(rs, "included_payments"),
            rs.getLong("overage_per_1000_halalas"), (Integer) rs.getObject("seat_limit"),
            nullableLong(rs, "ai_token_limit"));

    private static final RowMapper<Subscription> SUBSCRIPTION = (rs, n) -> new Subscription(
            rs.getLong("organization_id"), rs.getString("plan_code"), rs.getTimestamp("effective_from").toInstant(),
            rs.getTimestamp("effective_to") == null ? null : rs.getTimestamp("effective_to").toInstant(),
            rs.getString("changed_by"));

    @Override
    public List<Plan> activePlans() {
        return jdbc.query("SELECT * FROM billing_plans WHERE active ORDER BY display_order", PLAN);
    }

    @Override
    public Optional<Plan> plan(String code) {
        return jdbc.query("SELECT * FROM billing_plans WHERE code = ?", PLAN, code).stream().findFirst();
    }

    @Override
    public Optional<Subscription> currentSubscription(long organizationId) {
        return jdbc.query("SELECT * FROM billing_subscriptions WHERE organization_id = ? AND effective_to IS NULL",
                SUBSCRIPTION, organizationId).stream().findFirst();
    }

    @Override
    public Optional<Subscription> subscriptionAt(long organizationId, Instant instant) {
        return jdbc.query("""
                SELECT * FROM billing_subscriptions
                WHERE organization_id = ? AND effective_from <= ? AND (effective_to IS NULL OR effective_to > ?)
                ORDER BY effective_from DESC LIMIT 1
                """, SUBSCRIPTION, organizationId, Timestamp.from(instant), Timestamp.from(instant))
                .stream().findFirst();
    }

    @Override
    public void switchPlan(long organizationId, String planCode, Instant at, String changedBy) {
        // Lock the current row so two concurrent changes cannot both end it and leave two current rows
        // (the partial unique index would reject the second insert anyway).
        jdbc.query("SELECT id FROM billing_subscriptions WHERE organization_id = ? AND effective_to IS NULL FOR UPDATE",
                rs -> { }, organizationId);
        jdbc.update("UPDATE billing_subscriptions SET effective_to = ? WHERE organization_id = ? AND effective_to IS NULL",
                Timestamp.from(at), organizationId);
        jdbc.update("""
                INSERT INTO billing_subscriptions (organization_id, plan_code, effective_from, changed_by)
                VALUES (?, ?, ?, ?)
                """, organizationId, planCode, Timestamp.from(at), changedBy);
    }

    @Override
    public Optional<Statement> frozenStatement(long organizationId, YearMonth month) {
        return jdbc.query("SELECT * FROM billing_statements WHERE organization_id = ? AND period_month = ?",
                this::statement, organizationId, Date.valueOf(month.atDay(1))).stream().findFirst();
    }

    @Override
    public List<Statement> frozenStatements(long organizationId) {
        return jdbc.query("SELECT * FROM billing_statements WHERE organization_id = ? ORDER BY period_month DESC LIMIT 36",
                this::statement, organizationId);
    }

    @Override
    public boolean freeze(long organizationId, Statement s) {
        return jdbc.update("""
                INSERT INTO billing_statements (organization_id, period_month, plan_code, currency, payments, ai_tokens,
                                                seats, subtotal_halalas, vat_halalas, total_halalas, lines)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS JSONB))
                ON CONFLICT (organization_id, period_month) DO NOTHING
                """, organizationId, Date.valueOf(s.period().atDay(1)), s.planCode(), s.currency(),
                s.usage().payments(), s.usage().aiTokens(), (int) s.usage().seats(), s.subtotalMinor(), s.vatMinor(),
                s.totalMinor(), write(s.lines())) == 1;
    }

    private Statement statement(ResultSet rs, int n) throws SQLException {
        return new Statement(YearMonth.from(rs.getDate("period_month").toLocalDate()), rs.getString("plan_code"),
                rs.getString("currency"), new Usage(rs.getLong("payments"), rs.getLong("ai_tokens"), rs.getInt("seats")),
                read(rs.getString("lines")), rs.getLong("subtotal_halalas"), rs.getLong("vat_halalas"),
                rs.getLong("total_halalas"), true);
    }

    private String write(List<Statement.Line> lines) {
        return json.writeValueAsString(lines);
    }

    private List<Statement.Line> read(String value) {
        return json.readValue(value, LINES);
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
