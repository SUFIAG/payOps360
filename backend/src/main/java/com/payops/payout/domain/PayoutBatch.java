package com.payops.payout.domain;

import com.payops.shared.domain.ConflictException;

import java.time.Instant;

/**
 * A maker-checker payout batch. The creator (maker, PAYOUT_REQUEST) can never approve it; when
 * {@code secondApprovalRequired} two different checkers (PAYOUT_APPROVE) must approve, neither
 * of them the creator. Items are executed by the processor once APPROVED.
 */
public record PayoutBatch(Long id, long organizationId, String reference, String name, PayoutSource source,
                          PayoutBatchStatus status, boolean secondApprovalRequired, long createdBy,
                          String createdByEmail, Long firstApprovedBy, String firstApprovedByEmail,
                          Instant firstApprovedAt, Long approvedBy, String approvedByEmail, Instant approvedAt,
                          Long decidedBy, String decidedByEmail, String decisionNote, Instant submittedAt,
                          Instant processingStartedAt, Instant completedAt, int itemCount, int succeededCount,
                          int failedCount, Instant createdAt, Instant updatedAt, long version) {

    public static PayoutBatch draft(long organizationId, String reference, String name, PayoutSource source,
                                    long createdBy, String createdByEmail, int itemCount, Instant now) {
        return new PayoutBatch(null, organizationId, reference, name, source, PayoutBatchStatus.DRAFT, false,
                createdBy, createdByEmail, null, null, null, null, null, null, null, null, null, null, null, null,
                itemCount, 0, 0, now, now, 0);
    }

    /** Sends the batch for approval; {@code secondApproval} comes from the organisation's thresholds. */
    public PayoutBatch submit(boolean secondApproval, Instant now) {
        require(PayoutBatchStatus.PENDING_APPROVAL);
        return new PayoutBatch(id, organizationId, reference, name, source, PayoutBatchStatus.PENDING_APPROVAL,
                secondApproval, createdBy, createdByEmail, null, null, null, null, null, null, null, null, null, now,
                null, null, itemCount, 0, 0, createdAt, now, version);
    }

    /**
     * One approval. Returns the batch still PENDING_APPROVAL (first of two approvals recorded) or
     * APPROVED.
     */
    public PayoutBatch approve(long approverId, String approverEmail, Instant now) {
        require(PayoutBatchStatus.APPROVED);
        if (approverId == createdBy) {
            throw new FourEyesRequiredException(
                    "A payout batch must be approved by someone other than the person who created it");
        }
        if (secondApprovalRequired && firstApprovedBy == null) {
            return new PayoutBatch(id, organizationId, reference, name, source, PayoutBatchStatus.PENDING_APPROVAL,
                    true, createdBy, createdByEmail, approverId, approverEmail, now, null, null, null, null, null,
                    null, submittedAt, null, null, itemCount, 0, 0, createdAt, now, version);
        }
        if (secondApprovalRequired && firstApprovedBy == approverId) {
            throw new FourEyesRequiredException(
                    "This batch is above the approval threshold and needs a second, different approver");
        }
        return new PayoutBatch(id, organizationId, reference, name, source, PayoutBatchStatus.APPROVED,
                secondApprovalRequired, createdBy, createdByEmail, firstApprovedBy, firstApprovedByEmail,
                firstApprovedAt, approverId, approverEmail, now, null, null, null, submittedAt, null, null, itemCount,
                0, 0, createdAt, now, version);
    }

    /** True once the first of two required approvals is recorded. */
    public boolean awaitingSecondApproval() {
        return status == PayoutBatchStatus.PENDING_APPROVAL && secondApprovalRequired && firstApprovedBy != null;
    }

    public PayoutBatch reject(long deciderId, String deciderEmail, String note, Instant now) {
        require(PayoutBatchStatus.REJECTED);
        return decided(PayoutBatchStatus.REJECTED, deciderId, deciderEmail, note, now);
    }

    public PayoutBatch cancel(long deciderId, String deciderEmail, String note, Instant now) {
        require(PayoutBatchStatus.CANCELLED);
        return decided(PayoutBatchStatus.CANCELLED, deciderId, deciderEmail, note, now);
    }

    public PayoutBatch startProcessing(Instant now) {
        require(PayoutBatchStatus.PROCESSING);
        return new PayoutBatch(id, organizationId, reference, name, source, PayoutBatchStatus.PROCESSING,
                secondApprovalRequired, createdBy, createdByEmail, firstApprovedBy, firstApprovedByEmail,
                firstApprovedAt, approvedBy, approvedByEmail, approvedAt, decidedBy, decidedByEmail, decisionNote,
                submittedAt, now, null, itemCount, 0, 0, createdAt, now, version);
    }

    /** Closes a processed batch from its item outcomes. */
    public PayoutBatch finish(int succeeded, int failed, Instant now) {
        PayoutBatchStatus outcome = outcome(succeeded, failed);
        require(outcome);
        return new PayoutBatch(id, organizationId, reference, name, source, outcome, secondApprovalRequired,
                createdBy, createdByEmail, firstApprovedBy, firstApprovedByEmail, firstApprovedAt, approvedBy,
                approvedByEmail, approvedAt, decidedBy, decidedByEmail, decisionNote, submittedAt,
                processingStartedAt, now, itemCount, succeeded, failed, createdAt, now, version);
    }

    public static PayoutBatchStatus outcome(int succeeded, int failed) {
        if (failed == 0) {
            return PayoutBatchStatus.COMPLETED;
        }
        return succeeded == 0 ? PayoutBatchStatus.FAILED : PayoutBatchStatus.PARTIALLY_FAILED;
    }

    private PayoutBatch decided(PayoutBatchStatus next, long deciderId, String deciderEmail, String note,
                                Instant now) {
        return new PayoutBatch(id, organizationId, reference, name, source, next, secondApprovalRequired, createdBy,
                createdByEmail, firstApprovedBy, firstApprovedByEmail, firstApprovedAt, null, null, null, deciderId,
                deciderEmail, note, submittedAt, null, null, itemCount, 0, 0, createdAt, now, version);
    }

    private void require(PayoutBatchStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new ConflictException("PAYOUT_BATCH_INVALID_STATE",
                    "Payout batch " + reference + " is " + status + " and cannot become " + next);
        }
    }
}
