package com.payops.connector.domain;

import java.time.Instant;
import java.util.List;

/**
 * A provider webhook reduced to what PayOps360 acts on. Amounts are in minor units of
 * {@code currency}, exactly as the provider sent them; conversion happens in {@link MinorUnits}.
 */
public record NormalizedEvent(String externalEventId, String eventType, Kind kind, String externalPaymentId,
                              ProviderPaymentState paymentState, Long amountMinor, String currency,
                              String failureCode, String failureMessage, String merchantReference,
                              String customerRef, String cardLast4, String country, List<RefundInfo> refunds,
                              DisputeInfo dispute) {

    public NormalizedEvent {
        refunds = refunds == null ? List.of() : List.copyOf(refunds);
    }

    public enum Kind {
        PAYMENT_STATUS,
        REFUND,
        DISPUTE_OPENED,
        DISPUTE_RESOLVED,
        UNSUPPORTED
    }

    /**
     * One refund reported by the provider. When the provider only reports the running total
     * (Stripe's charge.amount_refunded without the refund list), {@code externalRefundId} is null
     * and {@code cumulative} is true.
     */
    public record RefundInfo(String externalRefundId, long amountMinor, boolean cumulative) {
    }

    /** Dispute details; {@code won} is set only for resolution events. */
    public record DisputeInfo(String externalDisputeId, String reasonCode, Long amountMinor, String currency,
                              Instant dueBy, Boolean won) {
    }

    public static NormalizedEvent unsupported(String externalEventId, String eventType) {
        return new NormalizedEvent(externalEventId, eventType, Kind.UNSUPPORTED, null, null, null, null, null, null,
                null, null, null, null, List.of(), null);
    }
}
