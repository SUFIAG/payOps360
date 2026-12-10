package com.payops.iso20022.domain;

import com.payops.payment.domain.PaymentStatus;

/**
 * ISO 20022 transaction status (ExternalPaymentTransactionStatus1Code) of a payment, as
 * reported in pacs.002 {@code TxSts}.
 *
 * @param code           PDNG, ACTC, ACSP, ACSC, RJCT or CANC
 * @param reason         proprietary status reason ({@code StsRsnInf/Rsn/Prtry}): the failure code of a rejection, else null
 * @param additionalInfo {@code StsRsnInf/AddtlInf}: REFUNDED or CHARGEBACK for reversed settlements, else null
 */
public record TransactionStatus(String code, String reason, String additionalInfo) {

    public static final String PENDING = "PDNG";
    public static final String ACCEPTED_TECHNICAL = "ACTC";
    public static final String ACCEPTED_SETTLEMENT_IN_PROCESS = "ACSP";
    public static final String ACCEPTED_SETTLEMENT_COMPLETED = "ACSC";
    public static final String REJECTED = "RJCT";
    public static final String CANCELLED = "CANC";

    /**
     * Maps the PayOps360 lifecycle onto ISO statuses. A refund or chargeback does not undo the
     * original settlement, so both stay ACSC and say what happened afterwards in AddtlInf.
     */
    public static TransactionStatus of(PaymentStatus status, String failureCode) {
        return switch (status) {
            case INITIATED, RETRY_PENDING, RETRY_IN_PROGRESS -> new TransactionStatus(PENDING, null, null);
            case AUTHORIZED -> new TransactionStatus(ACCEPTED_TECHNICAL, null, null);
            case CAPTURED, PROCESSING -> new TransactionStatus(ACCEPTED_SETTLEMENT_IN_PROCESS, null, null);
            case SETTLED -> new TransactionStatus(ACCEPTED_SETTLEMENT_COMPLETED, null, null);
            case FAILED, RETRY_FAILED -> new TransactionStatus(REJECTED,
                    failureCode == null || failureCode.isBlank() ? "UNKNOWN" : failureCode, null);
            case CANCELLED -> new TransactionStatus(CANCELLED, null, null);
            case REFUNDED -> new TransactionStatus(ACCEPTED_SETTLEMENT_COMPLETED, null, "REFUNDED");
            case CHARGEBACK -> new TransactionStatus(ACCEPTED_SETTLEMENT_COMPLETED, null, "CHARGEBACK");
        };
    }

    /** Whether the payment was accepted (AccptncDtTm is reported). */
    public boolean accepted() {
        return !PENDING.equals(code) && !REJECTED.equals(code) && !CANCELLED.equals(code);
    }
}
