package com.payops.payout.application.port.input;

import com.payops.payout.application.port.output.BankFileRepository.BankFile;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.util.List;

/** Bank host-to-host rail: send pain.001 files, apply pain.002 status reports. */
public interface BankRailUseCase {

    /** Writes SUBMITTED items into pain.001 files in the outbound folder. Returns files written. */
    int exportFiles();

    /** Reads status reports from the inbound folder. Returns files processed. */
    int importStatusReports();

    /** A status report uploaded by an approver (when the bank delivers it by another channel). */
    ImportResult applyUploadedReport(Actor actor, String fileName, byte[] content, RequestContext context);

    List<BankFile> files(long organizationId);

    record ImportResult(int succeeded, int failed, int pending, int unmatched) {
    }
}
