package com.payops.payment.application.port.output;

import com.payops.payment.domain.PaymentScreeningStatus;

/** Sanctions screening of a new payment's counterparty (screening module). */
public interface CounterpartyScreeningPort {

    /**
     * Screens the counterparty and stores any hits for review. Internal screening problems
     * come back as NOT_SCREENED rather than an exception.
     */
    Outcome screen(long organizationId, String paymentReference, String counterpartyName, String country);

    /**
     * @param hits    number of potential matches stored for review
     * @param summary short description of the matches for alerts, without the screened name
     */
    record Outcome(PaymentScreeningStatus status, int hits, String summary) {
    }
}
