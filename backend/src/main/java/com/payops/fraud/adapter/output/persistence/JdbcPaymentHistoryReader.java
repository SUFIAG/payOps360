package com.payops.fraud.adapter.output.persistence;

import com.payops.fraud.application.port.output.PaymentHistoryReader;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.function.Consumer;

/**
 * Reads the payments table directly (like the intelligence module's behaviour queries). The
 * velocity and history queries are served by ix_payments_customer
 * (organization_id, customer_ref, created_at DESC).
 */
@Component
@RequiredArgsConstructor
class JdbcPaymentHistoryReader implements PaymentHistoryReader {

    private static final int FETCH_SIZE = 1000;

    private final JdbcTemplate jdbc;

    @Override
    public Velocity velocity(long organizationId, String customerRef, String currency, Instant since, Instant until) {
        return jdbc.queryForObject("""
                SELECT count(*) AS n, coalesce(sum(amount) FILTER (WHERE currency = ?), 0) AS total
                FROM payments
                WHERE organization_id = ? AND customer_ref = ? AND created_at >= ? AND created_at < ?
                """, (rs, i) -> new Velocity(rs.getLong("n"), rs.getBigDecimal("total")),
                currency, organizationId, customerRef, Timestamp.from(since), Timestamp.from(until));
    }

    @Override
    public boolean hasPaymentsBefore(long organizationId, String customerRef, Instant until) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM payments
                               WHERE organization_id = ? AND customer_ref = ? AND created_at < ?)
                """, Boolean.class, organizationId, customerRef, Timestamp.from(until));
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public void forEachCreated(long organizationId, Instant from, Instant to, int maxRows,
                               Consumer<HistoricalPayment> sink) {
        jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    SELECT reference, customer_ref, amount, currency, country, risk_score, created_at
                    FROM payments
                    WHERE organization_id = ? AND created_at >= ? AND created_at < ?
                    ORDER BY created_at, id
                    LIMIT ?
                    """);
            ps.setLong(1, organizationId);
            ps.setTimestamp(2, Timestamp.from(from));
            ps.setTimestamp(3, Timestamp.from(to));
            ps.setInt(4, maxRows);
            ps.setFetchSize(FETCH_SIZE);
            return ps;
        }, rs -> {
            BigDecimal amount = rs.getBigDecimal("amount");
            sink.accept(new HistoricalPayment(rs.getString("reference"), rs.getString("customer_ref"), amount,
                    rs.getString("currency"), rs.getString("country"), rs.getInt("risk_score"),
                    rs.getTimestamp("created_at").toInstant()));
        });
    }
}
