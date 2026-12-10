package com.payops.refund.domain;

import com.payops.shared.domain.ConflictException;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A refund of (part of) a settled payment. Operator refunds go through maker-checker:
 * REQUESTED, then APPROVED by a second person, then SUBMITTED to the provider or SUCCEEDED
 * directly. Refunds the provider reports without a request are recorded as SUCCEEDED with no
 * requester.
 */
public record Refund(Long id, long organizationId, String paymentReference, BigDecimal amount, String currency,
                     String reason, RefundStatus status, Long requestedBy, String requestedByEmail, Long approvedBy,
                     String approvedByEmail, Instant decidedAt, String externalRefundId, String failureReason,
                     String processingNote, Instant createdAt, Instant updatedAt, long version) {

    public static final String PROVIDER = "provider";

    public static Refund request(long organizationId, String paymentReference, BigDecimal amount, String currency,
                                 String reason, long requestedBy, String requestedByEmail, Instant now) {
        return new Refund(null, organizationId, paymentReference, amount, currency, reason, RefundStatus.REQUESTED,
                requestedBy, requestedByEmail, null, null, null, null, null, null, now, now, 0);
    }

    public static Refund reportedByProvider(long organizationId, String paymentReference, BigDecimal amount,
                                            String currency, String externalRefundId, Instant now) {
        return new Refund(null, organizationId, paymentReference, amount, currency, "Refunded at the provider",
                RefundStatus.SUCCEEDED, null, PROVIDER, null, null, now, externalRefundId, null,
                "Reported by the provider; not requested in PayOps360", now, now, 0);
    }

    public Refund approve(long approverId, String approverEmail, Instant now) {
        requireStatus(RefundStatus.REQUESTED);
        if (requestedBy != null && requestedBy == approverId) {
            throw new FourEyesRequiredException();
        }
        return new Refund(id, organizationId, paymentReference, amount, currency, reason, RefundStatus.APPROVED,
                requestedBy, requestedByEmail, approverId, approverEmail, now, externalRefundId, null,
                processingNote, createdAt, now, version);
    }

    public Refund reject(long deciderId, String deciderEmail, String rejection, Instant now) {
        requireStatus(RefundStatus.REQUESTED);
        return new Refund(id, organizationId, paymentReference, amount, currency, reason, RefundStatus.REJECTED,
                requestedBy, requestedByEmail, deciderId, deciderEmail, now, externalRefundId, rejection,
                processingNote, createdAt, now, version);
    }

    public Refund submitted(String externalId, Instant now) {
        requireStatus(RefundStatus.APPROVED);
        return with(RefundStatus.SUBMITTED, externalId, null, "Submitted to the provider", now);
    }

    public Refund succeeded(String externalId, String note, Instant now) {
        if (status != RefundStatus.APPROVED && status != RefundStatus.SUBMITTED) {
            throw new ConflictException("REFUND_NOT_IN_FLIGHT", "Refund " + id + " is " + status);
        }
        return with(RefundStatus.SUCCEEDED, externalId == null ? externalRefundId : externalId, null,
                note == null ? processingNote : note, now);
    }

    public Refund failed(String failure, Instant now) {
        if (status != RefundStatus.APPROVED && status != RefundStatus.SUBMITTED) {
            throw new ConflictException("REFUND_NOT_IN_FLIGHT", "Refund " + id + " is " + status);
        }
        return with(RefundStatus.FAILED, externalRefundId, failure, processingNote, now);
    }

    private Refund with(RefundStatus next, String externalId, String failure, String note, Instant now) {
        return new Refund(id, organizationId, paymentReference, amount, currency, reason, next, requestedBy,
                requestedByEmail, approvedBy, approvedByEmail, decidedAt, externalId, failure, note, createdAt, now,
                version);
    }

    private void requireStatus(RefundStatus expected) {
        if (status != expected) {
            throw new ConflictException("REFUND_NOT_PENDING", "Refund " + id + " is " + status + ", not " + expected);
        }
    }
}
