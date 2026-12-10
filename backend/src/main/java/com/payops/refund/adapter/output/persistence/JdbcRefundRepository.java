package com.payops.refund.adapter.output.persistence;

import com.payops.shared.application.MerchantEventPublisher;
import java.util.LinkedHashMap;
import java.util.Map;
import com.payops.refund.application.port.output.RefundRepository;
import com.payops.refund.domain.Refund;
import com.payops.refund.domain.RefundStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcRefundRepository implements RefundRepository {

    private final JdbcTemplate jdbc;
    private final MerchantEventPublisher merchantEvents;

    private static final RowMapper<Refund> ROW = (rs, n) -> new Refund(rs.getLong("id"), rs.getLong("organization_id"),
            rs.getString("payment_reference"), amount(rs.getBigDecimal("amount"), rs.getString("currency")),
            rs.getString("currency"), rs.getString("reason"), RefundStatus.valueOf(rs.getString("status")),
            nullableLong(rs, "requested_by"), rs.getString("requested_by_email"), nullableLong(rs, "approved_by"),
            rs.getString("approved_by_email"), instant(rs, "decided_at"), rs.getString("external_refund_id"),
            rs.getString("failure_reason"), rs.getString("processing_note"), instant(rs, "created_at"),
            instant(rs, "updated_at"), rs.getLong("version"));

    @Override
    public Refund insert(Refund r) {
        Long id = jdbc.queryForObject("""
                INSERT INTO refunds (organization_id, payment_reference, amount, currency, reason, status, requested_by,
                                     requested_by_email, approved_by, approved_by_email, decided_at,
                                     external_refund_id, failure_reason, processing_note, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class, r.organizationId(), r.paymentReference(), r.amount(), r.currency(), r.reason(),
                r.status().name(), r.requestedBy(), r.requestedByEmail(), r.approvedBy(), r.approvedByEmail(),
                ts(r.decidedAt()), r.externalRefundId(), r.failureReason(), r.processingNote(), ts(r.createdAt()),
                ts(r.updatedAt()));
        Refund result = findById(r.organizationId(), id).orElseThrow();
        emit(result);
        return result;
    }

    @Override
    public Refund update(Refund r) {
        int rows = jdbc.update("""
                UPDATE refunds SET status = ?, approved_by = ?, approved_by_email = ?, decided_at = ?,
                                   external_refund_id = ?, failure_reason = ?, processing_note = ?, updated_at = ?,
                                   version = version + 1
                WHERE organization_id = ? AND id = ? AND version = ?
                """, r.status().name(), r.approvedBy(), r.approvedByEmail(), ts(r.decidedAt()), r.externalRefundId(),
                r.failureReason(), r.processingNote(), ts(r.updatedAt()), r.organizationId(), r.id(), r.version());
        if (rows != 1) {
            throw new OptimisticLockingFailureException("Refund " + r.id() + " was modified concurrently");
        }
        Refund result = findById(r.organizationId(), r.id()).orElseThrow();
        emit(result);
        return result;
    }

    @Override
    public Optional<Refund> findById(long organizationId, long id) {
        return jdbc.query("SELECT * FROM refunds WHERE organization_id = ? AND id = ?", ROW, organizationId, id)
                .stream().findFirst();
    }

    @Override
    public Optional<Refund> findByExternalId(long organizationId, String externalRefundId) {
        return jdbc.query("SELECT * FROM refunds WHERE organization_id = ? AND external_refund_id = ?", ROW,
                organizationId, externalRefundId).stream().findFirst();
    }

    @Override
    public List<Refund> forPayment(long organizationId, String paymentReference) {
        return jdbc.query("SELECT * FROM refunds WHERE organization_id = ? AND payment_reference = ? ORDER BY id",
                ROW, organizationId, paymentReference);
    }

    @Override
    public PageResult<Refund> search(long organizationId, RefundStatus status, PageQuery page) {
        String filter = status == null ? "" : " AND status = '" + status.name() + "'";
        Long total = jdbc.queryForObject("SELECT count(*) FROM refunds WHERE organization_id = ?" + filter,
                Long.class, organizationId);
        List<Refund> items = jdbc.query("SELECT * FROM refunds WHERE organization_id = ?" + filter
                        + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", ROW, organizationId, page.size(),
                (long) page.page() * page.size());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public void lockPayment(long organizationId, String paymentReference) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
                "refund:" + organizationId + ":" + paymentReference);
    }

    static BigDecimal amount(BigDecimal value, String currency) {
        int digits = Math.max(Currency.getInstance(currency).getDefaultFractionDigits(), 0);
        return value.setScale(digits, RoundingMode.HALF_UP);
    }

    static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    static Timestamp ts(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    /** Every stored refund change is offered to the tenant's webhook endpoints (same transaction). */
    private void emit(Refund r) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("refundId", r.id());
        data.put("paymentReference", r.paymentReference());
        data.put("amount", r.amount().toPlainString());
        data.put("currency", r.currency());
        data.put("status", r.status().name());
        data.put("externalRefundId", r.externalRefundId());
        data.put("failureReason", r.failureReason());
        data.put("updatedAt", String.valueOf(r.updatedAt()));
        merchantEvents.publish(r.organizationId(), "refund.updated", "refund:" + r.id(), data);
    }
}
