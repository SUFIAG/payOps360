package com.payops.payout.adapter.output.persistence;

import com.payops.payout.application.port.output.PayoutRepository;
import com.payops.payout.domain.PayoutBatch;
import com.payops.payout.domain.PayoutBatchStatus;
import com.payops.payout.domain.PayoutItem;
import com.payops.payout.domain.PayoutItemStatus;
import com.payops.payout.domain.PayoutSource;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import com.payops.shared.application.MerchantEventPublisher;
import com.payops.payout.application.port.output.BankFileRepository.BankFile;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import static com.payops.payout.adapter.output.persistence.Sql.amount;
import static com.payops.payout.adapter.output.persistence.Sql.instant;
import static com.payops.payout.adapter.output.persistence.Sql.nullableLong;
import static com.payops.payout.adapter.output.persistence.Sql.ts;

@Component
@RequiredArgsConstructor
class JdbcPayoutRepository implements PayoutRepository, com.payops.payout.application.port.output.BankFileRepository {

    private final JdbcTemplate jdbc;
    private final MerchantEventPublisher merchantEvents;

    private static final RowMapper<PayoutBatch> BATCH = (rs, n) -> new PayoutBatch(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getString("reference"), rs.getString("name"),
            PayoutSource.valueOf(rs.getString("source")), PayoutBatchStatus.valueOf(rs.getString("status")),
            rs.getBoolean("second_approval_required"), rs.getLong("created_by"), rs.getString("created_by_email"),
            nullableLong(rs, "first_approved_by"), rs.getString("first_approved_by_email"),
            instant(rs, "first_approved_at"), nullableLong(rs, "approved_by"), rs.getString("approved_by_email"),
            instant(rs, "approved_at"), nullableLong(rs, "decided_by"), rs.getString("decided_by_email"),
            rs.getString("decision_note"), instant(rs, "submitted_at"), instant(rs, "processing_started_at"),
            instant(rs, "completed_at"), rs.getInt("item_count"), rs.getInt("succeeded_count"),
            rs.getInt("failed_count"), instant(rs, "created_at"), instant(rs, "updated_at"), rs.getLong("version"));

    private static final RowMapper<PayoutItem> ITEM = (rs, n) -> new PayoutItem(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getLong("batch_id"), rs.getInt("line_no"), rs.getLong("beneficiary_id"),
            rs.getString("beneficiary_name"), rs.getString("iban"), rs.getString("country"),
            amount(rs.getBigDecimal("amount"), rs.getString("currency")), rs.getString("currency"),
            rs.getString("end_to_end_id"), rs.getString("remittance"),
            PayoutItemStatus.valueOf(rs.getString("status")), rs.getInt("attempts"), instant(rs, "next_attempt_at"),
            rs.getString("external_id"), rs.getString("failure_code"), rs.getString("failure_reason"),
            instant(rs, "completed_at"), instant(rs, "created_at"), instant(rs, "updated_at"));

    @Override
    public PayoutBatch insertBatch(PayoutBatch b) {
        Long id = jdbc.queryForObject("""
                INSERT INTO payout_batches (organization_id, reference, name, source, status, second_approval_required,
                       created_by, created_by_email, item_count, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class, b.organizationId(), b.reference(), b.name(), b.source().name(), b.status().name(),
                b.secondApprovalRequired(), b.createdBy(), b.createdByEmail(), b.itemCount(), ts(b.createdAt()),
                ts(b.updatedAt()));
        return findBatch(b.organizationId(), id).orElseThrow();
    }

    @Override
    public void insertItems(List<PayoutItem> items) {
        jdbc.batchUpdate("""
                INSERT INTO payout_items (organization_id, batch_id, line_no, beneficiary_id, beneficiary_name, iban,
                       country, amount, currency, end_to_end_id, remittance, status, attempts, next_attempt_at,
                       created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, items, 500, (ps, i) -> {
            ps.setLong(1, i.organizationId());
            ps.setLong(2, i.batchId());
            ps.setInt(3, i.lineNo());
            ps.setLong(4, i.beneficiaryId());
            ps.setString(5, i.beneficiaryName());
            ps.setString(6, i.iban());
            ps.setString(7, i.country());
            ps.setBigDecimal(8, i.amount());
            ps.setString(9, i.currency());
            ps.setString(10, i.endToEndId());
            ps.setString(11, i.remittance());
            ps.setString(12, i.status().name());
            ps.setInt(13, i.attempts());
            ps.setTimestamp(14, ts(i.nextAttemptAt()));
            ps.setTimestamp(15, ts(i.createdAt()));
            ps.setTimestamp(16, ts(i.updatedAt()));
        });
    }

    @Override
    public PayoutBatch updateBatch(PayoutBatch b) {
        int rows = jdbc.update("""
                UPDATE payout_batches SET status = ?, second_approval_required = ?, first_approved_by = ?,
                       first_approved_by_email = ?, first_approved_at = ?, approved_by = ?, approved_by_email = ?,
                       approved_at = ?, decided_by = ?, decided_by_email = ?, decision_note = ?, submitted_at = ?,
                       processing_started_at = ?, completed_at = ?, succeeded_count = ?, failed_count = ?,
                       updated_at = ?, version = version + 1
                WHERE organization_id = ? AND id = ? AND version = ?
                """, b.status().name(), b.secondApprovalRequired(), b.firstApprovedBy(), b.firstApprovedByEmail(),
                ts(b.firstApprovedAt()), b.approvedBy(), b.approvedByEmail(), ts(b.approvedAt()), b.decidedBy(),
                b.decidedByEmail(), b.decisionNote(), ts(b.submittedAt()), ts(b.processingStartedAt()),
                ts(b.completedAt()), b.succeededCount(), b.failedCount(), ts(b.updatedAt()), b.organizationId(),
                b.id(), b.version());
        if (rows != 1) {
            throw new OptimisticLockingFailureException("Payout batch " + b.reference() + " was modified concurrently");
        }
        PayoutBatch saved = findBatch(b.organizationId(), b.id()).orElseThrow();
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("batchReference", saved.reference());
        data.put("name", saved.name());
        data.put("status", saved.status().name());
        data.put("itemCount", saved.itemCount());
        data.put("succeededCount", saved.succeededCount());
        data.put("failedCount", saved.failedCount());
        data.put("updatedAt", String.valueOf(saved.updatedAt()));
        merchantEvents.publish(saved.organizationId(), "payout_batch.updated", saved.reference(), data);
        return saved;
    }

    @Override
    public Optional<PayoutBatch> findBatch(long organizationId, long batchId) {
        return jdbc.query("SELECT * FROM payout_batches WHERE organization_id = ? AND id = ?", BATCH, organizationId,
                batchId).stream().findFirst();
    }

    @Override
    public List<PayoutItem> items(long organizationId, long batchId) {
        return jdbc.query("SELECT * FROM payout_items WHERE organization_id = ? AND batch_id = ? ORDER BY line_no",
                ITEM, organizationId, batchId);
    }

    @Override
    public PageResult<PayoutBatch> search(long organizationId, PayoutBatchStatus status, PageQuery page) {
        String filter = status == null ? "" : " AND status = '" + status.name() + "'";
        Long total = jdbc.queryForObject("SELECT count(*) FROM payout_batches WHERE organization_id = ?" + filter,
                Long.class, organizationId);
        List<PayoutBatch> items = jdbc.query("SELECT * FROM payout_batches WHERE organization_id = ?" + filter
                        + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", BATCH, organizationId, page.size(),
                (long) page.page() * page.size());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public Map<Long, Map<String, BigDecimal>> totals(long organizationId, Collection<Long> batchIds) {
        Map<Long, Map<String, BigDecimal>> totals = new HashMap<>();
        if (batchIds.isEmpty()) {
            return totals;
        }
        String placeholders = String.join(",", batchIds.stream().map(id -> "?").toList());
        Object[] args = new Object[batchIds.size() + 1];
        args[0] = organizationId;
        int i = 1;
        for (Long id : batchIds) {
            args[i++] = id;
        }
        jdbc.query("SELECT batch_id, currency, sum(amount) AS total FROM payout_items WHERE organization_id = ? "
                + "AND batch_id IN (" + placeholders + ") GROUP BY batch_id, currency", rs -> {
            String currency = rs.getString("currency");
            totals.computeIfAbsent(rs.getLong("batch_id"), k -> new TreeMap<>())
                    .put(currency, amount(rs.getBigDecimal("total"), currency));
        }, args);
        return totals;
    }

    @Override
    public Map<PayoutBatchStatus, Long> countByStatus(long organizationId) {
        Map<PayoutBatchStatus, Long> counts = new EnumMap<>(PayoutBatchStatus.class);
        jdbc.query("SELECT status, count(*) AS n FROM payout_batches WHERE organization_id = ? GROUP BY status",
                rs -> {
                    counts.put(PayoutBatchStatus.valueOf(rs.getString("status")), rs.getLong("n"));
                }, organizationId);
        return counts;
    }

    @Override
    public Map<String, BigDecimal> paidSince(long organizationId, Instant since) {
        Map<String, BigDecimal> paid = new TreeMap<>();
        jdbc.query("SELECT currency, sum(amount) AS total FROM payout_items WHERE organization_id = ? "
                + "AND status = 'SUCCEEDED' AND completed_at >= ? GROUP BY currency", rs -> {
            String currency = rs.getString("currency");
            paid.put(currency, amount(rs.getBigDecimal("total"), currency));
        }, organizationId, ts(since));
        return paid;
    }

    @Override
    public long failedItemsSince(long organizationId, Instant since) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM payout_items WHERE organization_id = ? "
                + "AND status = 'FAILED' AND completed_at >= ?", Long.class, organizationId, ts(since));
        return count == null ? 0 : count;
    }

    @Override
    public Set<Long> blockedBeneficiaries(long organizationId, long batchId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT b.id FROM payout_items i
                JOIN payout_beneficiaries b ON b.id = i.beneficiary_id AND b.organization_id = i.organization_id
                WHERE i.organization_id = ? AND i.batch_id = ?
                  AND b.screening_status IN ('PENDING_REVIEW', 'BLOCKED')
                """, Long.class, organizationId, batchId));
    }

    @Override
    public void cancelOpenItems(long organizationId, long batchId, Instant now) {
        jdbc.update("UPDATE payout_items SET status = 'CANCELLED', next_attempt_at = NULL, updated_at = ? "
                + "WHERE organization_id = ? AND batch_id = ? AND status IN ('PENDING', 'RETRY')", ts(now),
                organizationId, batchId);
    }

    @Override
    public List<PayoutBatch> approvedBatches(int limit) {
        return jdbc.query("SELECT * FROM payout_batches WHERE status = 'APPROVED' ORDER BY approved_at, id LIMIT ?",
                BATCH, limit);
    }

    @Override
    public List<PayoutItem> claimDueItems(Instant now, Instant staleBefore, int limit) {
        Timestamp at = ts(now);
        return jdbc.query("""
                UPDATE payout_items SET status = 'PROCESSING', attempts = attempts + 1, updated_at = ?
                WHERE id IN (
                    SELECT i.id FROM payout_items i
                    JOIN payout_batches b ON b.id = i.batch_id
                    WHERE b.status = 'PROCESSING'
                      AND ((i.status IN ('PENDING', 'RETRY') AND (i.next_attempt_at IS NULL OR i.next_attempt_at <= ?))
                           OR (i.status = 'PROCESSING' AND i.updated_at < ?))
                    ORDER BY i.batch_id, i.line_no
                    LIMIT ?
                    FOR UPDATE OF i SKIP LOCKED)
                RETURNING *
                """, ITEM, at, at, ts(staleBefore), limit);
    }

    @Override
    public void updateItem(PayoutItem i) {
        int rows = jdbc.update("""
                UPDATE payout_items SET status = ?, next_attempt_at = ?, external_id = ?, failure_code = ?,
                       failure_reason = ?, completed_at = ?, updated_at = ?
                WHERE organization_id = ? AND id = ? AND status = 'PROCESSING'
                """, i.status().name(), ts(i.nextAttemptAt()), i.externalId(), i.failureCode(),
                i.failureReason() == null ? null : i.failureReason().length() > 500
                        ? i.failureReason().substring(0, 500) : i.failureReason(),
                ts(i.completedAt()), ts(i.updatedAt()), i.organizationId(), i.id());
        if (rows == 1) {
            Map<String, Object> data = new java.util.LinkedHashMap<>();
            data.put("batchId", i.batchId());
            data.put("lineNo", i.lineNo());
            data.put("endToEndId", i.endToEndId());
            data.put("beneficiaryName", i.beneficiaryName());
            data.put("ibanLast4", i.iban() == null || i.iban().length() < 4 ? null : i.iban().substring(i.iban().length() - 4));
            data.put("amount", i.amount().toPlainString());
            data.put("currency", i.currency());
            data.put("status", i.status().name());
            data.put("failureCode", i.failureCode());
            data.put("updatedAt", String.valueOf(i.updatedAt()));
            merchantEvents.publish(i.organizationId(), "payout_item.updated", i.endToEndId(), data);
        }
    }

    @Override
    public List<PayoutBatch> finishableBatches(int limit) {
        return jdbc.query("""
                SELECT * FROM payout_batches b
                WHERE b.status = 'PROCESSING'
                  AND NOT EXISTS (SELECT 1 FROM payout_items i WHERE i.batch_id = b.id
                                  AND i.status IN ('PENDING', 'PROCESSING', 'RETRY', 'SUBMITTED'))
                ORDER BY b.id LIMIT ?
                """, BATCH, limit);
    }

    @Override
    public int[] outcomeCounts(long organizationId, long batchId) {
        int[] counts = new int[2];
        jdbc.query("SELECT status, count(*) AS n FROM payout_items WHERE organization_id = ? AND batch_id = ? "
                + "GROUP BY status", rs -> {
            String status = rs.getString("status");
            if ("SUCCEEDED".equals(status)) {
                counts[0] = rs.getInt("n");
            } else if ("FAILED".equals(status)) {
                counts[1] = rs.getInt("n");
            }
        }, organizationId, batchId);
        return counts;
    }

    // ------------------------------------------------------------------ bank host-to-host

    @Override
    public List<long[]> unfiledBatches(int limit) {
        return jdbc.query("SELECT DISTINCT organization_id, batch_id FROM payout_items WHERE status = 'SUBMITTED' "
                + "AND bank_file_id IS NULL ORDER BY batch_id LIMIT ?", (rs, i) -> new long[]{rs.getLong(1),
                rs.getLong(2)}, limit);
    }

    @Override
    public List<PayoutItem> unfiledItems(long organizationId, long batchId) {
        return jdbc.query("SELECT * FROM payout_items WHERE organization_id = ? AND batch_id = ? "
                + "AND status = 'SUBMITTED' AND bank_file_id IS NULL ORDER BY line_no FOR UPDATE SKIP LOCKED", ITEM,
                organizationId, batchId);
    }

    @Override
    public long recordFile(Long organizationId, String direction, String fileName, String messageId, String sha256,
                           int itemCount, String status, String detail, Instant now) {
        Long id = jdbc.queryForObject("INSERT INTO payout_bank_files (organization_id, direction, file_name, "
                        + "message_id, sha256, item_count, status, detail, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (direction, file_name) DO UPDATE SET status = EXCLUDED.status, detail = EXCLUDED.detail "
                        + "RETURNING id", Long.class, organizationId, direction, fileName, messageId, sha256, itemCount,
                status, detail, ts(now));
        return id == null ? 0 : id;
    }

    @Override
    public boolean fileKnown(String direction, String fileName) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM payout_bank_files "
                + "WHERE direction = ? AND file_name = ?)", Boolean.class, direction, fileName));
    }

    @Override
    public void markFiled(List<Long> itemIds, long fileId) {
        for (Long id : itemIds) {
            jdbc.update("UPDATE payout_items SET bank_file_id = ? WHERE id = ? AND status = 'SUBMITTED'", fileId, id);
        }
    }

    @Override
    public Optional<Long> outboundFileByMessageId(String messageId) {
        return jdbc.queryForList("SELECT id FROM payout_bank_files WHERE direction = 'OUT' AND message_id = ?",
                Long.class, messageId).stream().findFirst();
    }

    @Override
    public List<String> submittedEndToEndIds(long fileId) {
        return jdbc.queryForList("SELECT end_to_end_id FROM payout_items WHERE bank_file_id = ? AND status = 'SUBMITTED'",
                String.class, fileId);
    }

    @Override
    public Optional<PayoutItem> settle(String endToEndId, boolean succeeded, String externalId, String failureCode,
                                       String failureReason, Instant now) {
        List<PayoutItem> rows = jdbc.query("UPDATE payout_items SET status = ?, external_id = COALESCE(?, external_id), "
                        + "failure_code = ?, failure_reason = ?, completed_at = ?, updated_at = ? "
                        + "WHERE end_to_end_id = ? AND status = 'SUBMITTED' RETURNING *", ITEM,
                succeeded ? "SUCCEEDED" : "FAILED", externalId, failureCode, failureReason, ts(now), ts(now), endToEndId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        PayoutItem i = rows.get(0);
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("batchId", i.batchId());
        data.put("lineNo", i.lineNo());
        data.put("endToEndId", i.endToEndId());
        data.put("beneficiaryName", i.beneficiaryName());
        data.put("amount", i.amount().toPlainString());
        data.put("currency", i.currency());
        data.put("status", i.status().name());
        data.put("failureCode", i.failureCode());
        data.put("updatedAt", String.valueOf(i.updatedAt()));
        merchantEvents.publish(i.organizationId(), "payout_item.updated", i.endToEndId(), data);
        return Optional.of(i);
    }

    @Override
    public List<BankFile> recentFiles(long organizationId, int limit) {
        return jdbc.query("SELECT * FROM payout_bank_files WHERE organization_id = ? ORDER BY created_at DESC LIMIT ?",
                (rs, n) -> new BankFile(rs.getLong("id"), rs.getString("direction"), rs.getString("file_name"),
                        rs.getString("message_id"), rs.getInt("item_count"), rs.getString("status"),
                        rs.getString("detail"), rs.getTimestamp("created_at").toInstant()), organizationId, limit);
    }
}
