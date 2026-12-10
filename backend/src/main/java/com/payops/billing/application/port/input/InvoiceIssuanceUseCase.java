package com.payops.billing.application.port.input;

public interface InvoiceIssuanceUseCase {

    /** Issues an invoice for every frozen statement with a positive total that has none yet. */
    int issuePending();
}
