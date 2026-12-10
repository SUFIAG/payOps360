package com.payops.ledger.adapter.output.persistence;

import com.payops.ledger.application.port.output.LedgerSourceFeed;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/** Reads the payments, refunds and payout_items tables directly (system scope, all organisations). */
@Component
@RequiredArgsConstructor
class JdbcLedgerSourceFeed implements LedgerSourceFeed {

    private final JdbcTemplate jdbc;

    @Override
    public Cursor cursor(Source source) {
        return jdbc.queryForObject("SELECT cursor_at, cursor_id FROM ledger_sync_state WHERE source = ?",
                (rs, n) -> new Cursor(rs.getTimestamp("cursor_at").toInstant(), rs.getLong("cursor_id")),
                source.name());
    }

    @Override
    public void saveCursor(Source source, Cursor cursor, int posted) {
        jdbc.update("""
                UPDATE ledger_sync_state SET cursor_at = ?, cursor_id = ?, last_run_at = now(),
                       last_posted = last_posted + ? WHERE source = ?
                """, Timestamp.from(cursor.at()), cursor.id(), posted, source.name());
    }

    @Override
    public List<PaymentRow> payments(Cursor after, Instant upTo, int limit) {
        return jdbc.query("""
                SELECT p.organization_id, p.id, p.reference, p.amount, p.currency, p.status, p.status_changed_at,
                       p.updated_at,
                       (SELECT max(ev.occurred_at) FROM payment_events ev
                         WHERE ev.payment_id = p.id AND ev.to_status = 'CAPTURED') AS captured_at,
                       (SELECT max(ev.occurred_at) FROM payment_events ev
                         WHERE ev.payment_id = p.id AND ev.to_status = 'SETTLED') AS settled_at
                FROM payments p
                WHERE (p.updated_at, p.id) > (?, ?) AND p.updated_at < ?
                ORDER BY p.updated_at, p.id
                LIMIT ?
                """, (rs, n) -> new PaymentRow(rs.getLong("organization_id"), rs.getLong("id"),
                rs.getString("reference"), rs.getBigDecimal("amount"), rs.getString("currency"),
                rs.getString("status"), instant(rs, "captured_at"), instant(rs, "settled_at"),
                instant(rs, "status_changed_at"), instant(rs, "updated_at")),
                Timestamp.from(after.at()), after.id(), Timestamp.from(upTo), limit);
    }

    @Override
    public List<RefundRow> refunds(Cursor after, Instant upTo, int limit) {
        return jdbc.query("""
                SELECT organization_id, id, payment_reference, amount, currency, status, updated_at
                FROM refunds
                WHERE (updated_at, id) > (?, ?) AND updated_at < ?
                ORDER BY updated_at, id
                LIMIT ?
                """, (rs, n) -> new RefundRow(rs.getLong("organization_id"), rs.getLong("id"),
                rs.getString("payment_reference"), rs.getBigDecimal("amount"), rs.getString("currency"),
                rs.getString("status"), instant(rs, "updated_at")),
                Timestamp.from(after.at()), after.id(), Timestamp.from(upTo), limit);
    }

    @Override
    public List<PayoutItemRow> payoutItems(Cursor after, Instant upTo, int limit) {
        return jdbc.query("""
                SELECT organization_id, id, beneficiary_name, amount, currency, status, completed_at, updated_at
                FROM payout_items
                WHERE (updated_at, id) > (?, ?) AND updated_at < ?
                ORDER BY updated_at, id
                LIMIT ?
                """, (rs, n) -> new PayoutItemRow(rs.getLong("organization_id"), rs.getLong("id"),
                rs.getString("beneficiary_name"), rs.getBigDecimal("amount"), rs.getString("currency"),
                rs.getString("status"), instant(rs, "completed_at"), instant(rs, "updated_at")),
                Timestamp.from(after.at()), after.id(), Timestamp.from(upTo), limit);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
