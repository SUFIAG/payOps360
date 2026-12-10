package com.payops.payout.application.port.output;

import com.payops.payout.domain.PayoutBatch;
import com.payops.payout.domain.PayoutBatchStatus;
import com.payops.payout.domain.PayoutItem;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Batches and items. The processor methods work across tenants (system scope). */
public interface PayoutRepository {

    PayoutBatch insertBatch(PayoutBatch batch);

    void insertItems(List<PayoutItem> items);

    /** Optimistic: fails when the version changed. */
    PayoutBatch updateBatch(PayoutBatch batch);

    Optional<PayoutBatch> findBatch(long organizationId, long batchId);

    List<PayoutItem> items(long organizationId, long batchId);

    PageResult<PayoutBatch> search(long organizationId, PayoutBatchStatus status, PageQuery page);

    Map<Long, Map<String, BigDecimal>> totals(long organizationId, Collection<Long> batchIds);

    Map<PayoutBatchStatus, Long> countByStatus(long organizationId);

    Map<String, BigDecimal> paidSince(long organizationId, Instant since);

    long failedItemsSince(long organizationId, Instant since);

    /** Beneficiaries of the batch whose screening status blocks payouts. */
    Set<Long> blockedBeneficiaries(long organizationId, long batchId);

    /** Marks the open items of a rejected or cancelled batch CANCELLED. */
    void cancelOpenItems(long organizationId, long batchId, Instant now);

    // ------------------------------------------------------------- processor (all tenants)

    List<PayoutBatch> approvedBatches(int limit);

    /**
     * Atomically claims due items of PROCESSING batches: PENDING or RETRY items whose next
     * attempt is due, and PROCESSING items whose claim is older than {@code staleBefore}. Claimed
     * items become PROCESSING with attempts incremented.
     */
    List<PayoutItem> claimDueItems(Instant now, Instant staleBefore, int limit);

    /** Records the outcome of a claimed item. */
    void updateItem(PayoutItem item);

    /** PROCESSING batches that have no open items left. */
    List<PayoutBatch> finishableBatches(int limit);

    /** [succeeded, failed] item counts of a batch. */
    int[] outcomeCounts(long organizationId, long batchId);
}
