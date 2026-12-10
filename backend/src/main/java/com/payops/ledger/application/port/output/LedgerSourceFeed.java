package com.payops.ledger.application.port.output;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Change feed over the tables the ledger posts from, in (updated_at, id) order, across all
 * organisations. Each source has a stored cursor.
 */
public interface LedgerSourceFeed {

    enum Source { PAYMENTS, REFUNDS, PAYOUT_ITEMS }

    record Cursor(Instant at, long id) {
    }

    Cursor cursor(Source source);

    void saveCursor(Source source, Cursor cursor, int posted);

    List<PaymentRow> payments(Cursor after, Instant upTo, int limit);

    List<RefundRow> refunds(Cursor after, Instant upTo, int limit);

    List<PayoutItemRow> payoutItems(Cursor after, Instant upTo, int limit);

    /**
     * @param capturedAt last time the payment entered CAPTURED (null if never)
     * @param settledAt  last time the payment entered SETTLED (null if never)
     */
    record PaymentRow(long organizationId, long id, String reference, BigDecimal amount, String currency,
                      String status, Instant capturedAt, Instant settledAt, Instant statusChangedAt,
                      Instant updatedAt) {
    }

    record RefundRow(long organizationId, long id, String paymentReference, BigDecimal amount, String currency,
                     String status, Instant updatedAt) {
    }

    record PayoutItemRow(long organizationId, long id, String beneficiaryName, BigDecimal amount, String currency,
                         String status, Instant completedAt, Instant updatedAt) {
    }
}
