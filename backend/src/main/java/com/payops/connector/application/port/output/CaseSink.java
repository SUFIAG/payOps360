package com.payops.connector.application.port.output;

import com.payops.connector.domain.NormalizedEvent;

/** Hands refund and dispute facts reported by a provider to the refund module. */
public interface CaseSink {

    void refundReported(long organizationId, String paymentReference, NormalizedEvent.RefundInfo refund,
                        String currency);

    void disputeOpened(long organizationId, String paymentReference, NormalizedEvent.DisputeInfo dispute,
                       String fallbackCurrency);

    void disputeResolved(long organizationId, String paymentReference, NormalizedEvent.DisputeInfo dispute,
                         String fallbackCurrency);
}
