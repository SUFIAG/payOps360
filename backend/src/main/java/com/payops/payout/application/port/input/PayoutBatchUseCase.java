package com.payops.payout.application.port.input;

import com.payops.payout.domain.PayoutBatch;
import com.payops.payout.domain.PayoutBatchStatus;
import com.payops.payout.domain.PayoutItem;
import com.payops.payout.domain.PayoutLine;
import com.payops.payout.domain.PayoutSettings;
import com.payops.payout.domain.PayoutSource;
import com.payops.payout.domain.RowError;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maker-checker payout batches. Single payouts are batches of one. Creation validates every
 * row and creates nothing when any row is invalid
 * ({@link com.payops.payout.domain.PayoutValidationException}).
 */
public interface PayoutBatchUseCase {

    PayoutBatch create(Actor actor, CreateCommand command, RequestContext context);

    /** Parses and validates a CSV without creating anything. */
    CsvPreview previewCsv(Actor actor, String content);

    PayoutBatch createFromCsv(Actor actor, String name, String content, boolean submit, RequestContext context);

    /** A batch of one, submitted for approval straight away. */
    PayoutBatch createSingle(Actor actor, PayoutLine line, RequestContext context);

    PayoutBatch submit(Actor actor, long batchId, RequestContext context);

    /** Approval by a checker other than the creator; above the threshold, two different checkers. */
    PayoutBatch approve(Actor actor, long batchId, RequestContext context);

    PayoutBatch reject(Actor actor, long batchId, String reason, RequestContext context);

    /** The creator or another maker withdraws a batch that is not yet approved. */
    PayoutBatch cancel(Actor actor, long batchId, String reason, RequestContext context);

    PageResult<BatchSummary> search(long organizationId, PayoutBatchStatus status, PageQuery page);

    BatchDetail get(long organizationId, long batchId);

    Kpis kpis(long organizationId);

    /** Data for a pain.001 export; audited. */
    ExportData export(Actor actor, long batchId, RequestContext context);

    PayoutSettings settings(long organizationId);

    PayoutSettings updateSettings(Actor actor, SettingsCommand command, RequestContext context);

    int maxBatchItems();

    record CreateCommand(String name, List<PayoutLine> lines, boolean submit, PayoutSource source) {
    }

    record BatchSummary(PayoutBatch batch, Map<String, BigDecimal> totals) {
    }

    /** {@code blockedBeneficiaryIds}: beneficiaries of the batch whose screening blocks approval. */
    record BatchDetail(PayoutBatch batch, Map<String, BigDecimal> totals, List<PayoutItem> items,
                       Set<Long> blockedBeneficiaryIds) {
    }

    record CsvPreview(List<PreviewRow> rows, List<RowError> errors, Map<String, BigDecimal> totals, int maxRows) {

        public boolean valid() {
            return errors.isEmpty() && !rows.isEmpty();
        }
    }

    record PreviewRow(int row, String name, String iban, String bankName, String country, String currency,
                      BigDecimal amount, String reference, boolean valid) {
    }

    /**
     * @param pendingApproval  batches waiting for a checker
     * @param paidLast30Days   succeeded payout amounts per currency, last 30 days
     * @param failedItemsLast30Days items that failed in the last 30 days
     */
    record Kpis(Map<PayoutBatchStatus, Long> batchesByStatus, long pendingApproval, long processing,
                Map<String, BigDecimal> paidLast30Days, long failedItemsLast30Days, long beneficiariesInReview) {
    }

    record ExportData(PayoutBatch batch, List<PayoutItem> items, PayoutSettings settings, String initiatingParty) {
    }

    record SettingsCommand(String debtorName, String debtorIban, String debtorBic,
                           Map<String, BigDecimal> approvalThresholds) {
    }
}
