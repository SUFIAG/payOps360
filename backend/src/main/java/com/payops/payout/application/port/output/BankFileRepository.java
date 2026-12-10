package com.payops.payout.application.port.output;

import com.payops.payout.domain.PayoutItem;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Bank files sent and received, and the SUBMITTED items they carry. */
public interface BankFileRepository {

    /** (organization, batch) pairs with SUBMITTED items not yet written to a file. */
    List<long[]> unfiledBatches(int limit);

    List<PayoutItem> unfiledItems(long organizationId, long batchId);

    long recordFile(Long organizationId, String direction, String fileName, String messageId, String sha256,
                    int itemCount, String status, String detail, Instant now);

    boolean fileKnown(String direction, String fileName);

    void markFiled(List<Long> itemIds, long fileId);

    Optional<Long> outboundFileByMessageId(String messageId);

    List<String> submittedEndToEndIds(long fileId);

    /**
     * Settles one SUBMITTED item. Returns the settled item, or empty when no SUBMITTED item has that
     * end-to-end id (already settled, unknown, or another tenant's under row-level security).
     */
    Optional<PayoutItem> settle(String endToEndId, boolean succeeded, String externalId, String failureCode,
                                String failureReason, Instant now);

    List<BankFile> recentFiles(long organizationId, int limit);

    record BankFile(long id, String direction, String fileName, String messageId, int itemCount, String status,
                    String detail, Instant createdAt) {
    }
}
