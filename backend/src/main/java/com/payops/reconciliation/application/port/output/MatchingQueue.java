package com.payops.reconciliation.application.port.output;

/**
 * Hands a batch to the asynchronous matching engine. The job is recorded durably in the
 * caller's transaction: it exists exactly when the batch commits and survives restarts.
 * Submitting a batch that already has an open job is a no-op.
 */
public interface MatchingQueue {

    void submit(long organizationId, long batchId);
}
