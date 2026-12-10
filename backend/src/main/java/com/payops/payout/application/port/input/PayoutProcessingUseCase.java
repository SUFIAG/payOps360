package com.payops.payout.application.port.input;

/** Executes approved payout batches (called by the scheduled processor job). */
public interface PayoutProcessingUseCase {

    /**
     * Starts approved batches, sends due items through the payout gateway (retrying transient
     * errors with back-off) and closes batches whose items are all final.
     *
     * @return the number of items sent in this run
     */
    int processDue();
}
