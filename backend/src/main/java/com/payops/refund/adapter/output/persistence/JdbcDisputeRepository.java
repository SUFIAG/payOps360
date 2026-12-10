package com.payops.refund.adapter.output.persistence;

import com.payops.shared.application.MerchantEventPublisher;
import java.util.LinkedHashMap;
import java.util.Map;
import com.payops.refund.application.port.output.DisputeRepository;
import com.payops.refund.domain.Dispute;
import com.payops.refund.domain.DisputeStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

import static com.payops.refund.adapter.output.persistence.JdbcRefundRepository.amount;
import static com.payops.refund.adapter.output.persistence.JdbcRefundRepository.instant;
import static com.payops.refund.adapter.output.persistence.JdbcRefundRepository.ts;

@Component
@RequiredArgsConstructor
class JdbcDisputeRepository implements DisputeRepository {

    private final JdbcTemplate jdbc;
    private final MerchantEventPublisher merchantEvents;

    private static final RowMapper<Dispute> ROW = (rs, n) -> new Dispute(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getString("payment_reference"), rs.getString("external_dispute_id"),
            rs.getString("reason_code"), amount(rs.getBigDecimal("amount"), rs.getString("currency")),
            rs.getString("currency"), DisputeStatus.valueOf(rs.getString("status")), instant(rs, "due_by"),
            rs.getString("evidence_note"), rs.getString("opened_by"), rs.getString("resolution_note"),
            instant(rs, "resolved_at"), instant(rs, "created_at"), instant(rs, "updated_at"), rs.getLong("version"));

    @Override
    public Dispute insert(Dispute d) {
        Long id = jdbc.queryForObject("""
                INSERT INTO disputes (organization_id, payment_reference, external_dispute_id, reason_code, amount,
                                      currency, status, due_by, evidence_note, opened_by, resolution_note,
                                      resolved_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class, d.organizationId(), d.paymentReference(), d.externalDisputeId(), d.reasonCode(),
                d.amount(), d.currency(), d.status().name(), ts(d.dueBy()), d.evidenceNote(), d.openedBy(),
                d.resolutionNote(), ts(d.resolvedAt()), ts(d.createdAt()), ts(d.updatedAt()));
        Dispute result = findById(d.organizationId(), id).orElseThrow();
        emit(result);
        return result;
    }

    @Override
    public Dispute update(Dispute d) {
        int rows = jdbc.update("""
                UPDATE disputes SET status = ?, evidence_note = ?, resolution_note = ?, resolved_at = ?,
                                    updated_at = ?, version = version + 1
                WHERE organization_id = ? AND id = ? AND version = ?
                """, d.status().name(), d.evidenceNote(), d.resolutionNote(), ts(d.resolvedAt()), ts(d.updatedAt()),
                d.organizationId(), d.id(), d.version());
        if (rows != 1) {
            throw new OptimisticLockingFailureException("Dispute " + d.id() + " was modified concurrently");
        }
        Dispute result = findById(d.organizationId(), d.id()).orElseThrow();
        emit(result);
        return result;
    }

    @Override
    public Optional<Dispute> findById(long organizationId, long id) {
        return jdbc.query("SELECT * FROM disputes WHERE organization_id = ? AND id = ?", ROW, organizationId, id)
                .stream().findFirst();
    }

    @Override
    public Optional<Dispute> findByExternalId(long organizationId, String externalDisputeId) {
        return jdbc.query("SELECT * FROM disputes WHERE organization_id = ? AND external_dispute_id = ?", ROW,
                organizationId, externalDisputeId).stream().findFirst();
    }

    @Override
    public PageResult<Dispute> search(long organizationId, DisputeStatus status, PageQuery page) {
        String filter = status == null ? "" : " AND status = '" + status.name() + "'";
        Long total = jdbc.queryForObject("SELECT count(*) FROM disputes WHERE organization_id = ?" + filter,
                Long.class, organizationId);
        List<Dispute> items = jdbc.query("SELECT * FROM disputes WHERE organization_id = ?" + filter
                        + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", ROW, organizationId, page.size(),
                (long) page.page() * page.size());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    private void emit(Dispute d) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("disputeId", d.id());
        data.put("paymentReference", d.paymentReference());
        data.put("externalDisputeId", d.externalDisputeId());
        data.put("reasonCode", d.reasonCode());
        data.put("amount", d.amount() == null ? null : d.amount().toPlainString());
        data.put("currency", d.currency());
        data.put("status", d.status().name());
        data.put("dueBy", d.dueBy() == null ? null : d.dueBy().toString());
        data.put("updatedAt", String.valueOf(d.updatedAt()));
        merchantEvents.publish(d.organizationId(), "dispute.updated", "dispute:" + d.id(), data);
    }
}
