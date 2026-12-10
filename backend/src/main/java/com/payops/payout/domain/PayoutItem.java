package com.payops.payout.domain;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One credit transfer of a batch. Beneficiary name and IBAN are copied at creation, so later
 * edits of the beneficiary never change what was approved. {@code idempotencyKey} is stable
 * for the item, so a retry or a re-run after a crash cannot pay twice.
 */
public record PayoutItem(Long id, long organizationId, long batchId, int lineNo, long beneficiaryId,
                         String beneficiaryName, String iban, String country, BigDecimal amount, String currency,
                         String endToEndId, String remittance, PayoutItemStatus status, int attempts,
                         Instant nextAttemptAt, String externalId, String failureCode, String failureReason,
                         Instant completedAt, Instant createdAt, Instant updatedAt) {

    public static PayoutItem create(long organizationId, long batchId, int lineNo, long beneficiaryId,
                                    PayoutDetails details, BigDecimal amount, String endToEndId, Instant now) {
        return new PayoutItem(null, organizationId, batchId, lineNo, beneficiaryId, details.name(), details.iban(),
                details.country(), amount, details.currency(), endToEndId, details.reference(),
                PayoutItemStatus.PENDING, 0, now, null, null, null, null, now, now);
    }

    public String idempotencyKey() {
        return "payops-payout-item-" + id;
    }

    public PayoutItem succeeded(String external, Instant now) {
        return with(PayoutItemStatus.SUCCEEDED, null, external, null, null, now, now);
    }

    /** Handed to the bank; the final answer comes with its status report. */
    public PayoutItem submitted(String external, Instant now) {
        return with(PayoutItemStatus.SUBMITTED, null, external, null, null, null, now);
    }

    public PayoutItem failed(String code, String reason, Instant now) {
        return with(PayoutItemStatus.FAILED, null, externalId, code, reason, now, now);
    }

    public PayoutItem retryAt(Instant next, String code, String reason, Instant now) {
        return with(PayoutItemStatus.RETRY, next, externalId, code, reason, null, now);
    }

    private PayoutItem with(PayoutItemStatus next, Instant nextAttempt, String external, String code, String reason,
                            Instant completed, Instant now) {
        return new PayoutItem(id, organizationId, batchId, lineNo, beneficiaryId, beneficiaryName, iban, country,
                amount, currency, endToEndId, remittance, next, attempts, nextAttempt, external, code, reason,
                completed, createdAt, now);
    }
}
