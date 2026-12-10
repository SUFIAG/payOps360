package com.payops.payout.application.port.output;

import java.util.List;

/**
 * The folders shared with the bank: payment files go out, status reports come in. Implementations:
 * S3 (behind AWS Transfer Family SFTP, the bank connects to it) or a local/mounted directory.
 */
public interface BankFileChannel {

    void putOutbound(String fileName, byte[] content);

    /** Names of status-report files waiting in the inbound folder. */
    List<String> listInbound();

    byte[] readInbound(String fileName);

    /** Moves an inbound file out of the way once it is processed. */
    void archiveInbound(String fileName);
}
