package com.payops.payout.application.port.output;

import com.payops.payout.application.port.input.PayoutBatchUseCase.ExportData;

import java.time.Instant;
import java.util.List;

/** ISO 20022: pain.001 out, pain.002 in. */
public interface BankFileFormat {

    String messageId(ExportData data, Instant now);

    byte[] pain001(ExportData data, Instant now, String messageId);

    /** @throws IllegalArgumentException when the file is not a readable pain.002 */
    StatusReport parsePain002(byte[] content);

    /**
     * @param groupStatus  GrpSts of the original message (RJCT rejects every transaction in it)
     * @param transactions per-transaction statuses (may be empty when only the group status is given)
     */
    record StatusReport(String originalMessageId, String groupStatus, String groupReasonCode,
                        List<TransactionStatus> transactions) {
    }

    record TransactionStatus(String endToEndId, String status, String reasonCode, String additionalInfo,
                             String bankReference) {
    }
}
