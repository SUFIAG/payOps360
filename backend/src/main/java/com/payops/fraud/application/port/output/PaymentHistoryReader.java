package com.payops.fraud.application.port.output;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.function.Consumer;

/** Read access to the organisation's payments for velocity rules and backtests. */
public interface PaymentHistoryReader {

    /** Payments of the customer created in [since, until) and the sum of those in {@code currency}. */
    Velocity velocity(long organizationId, String customerRef, String currency, Instant since, Instant until);

    /** True when the customer has a payment created before {@code until}. */
    boolean hasPaymentsBefore(long organizationId, String customerRef, Instant until);

    /** Payments created in [from, to), oldest first, at most {@code maxRows}. */
    void forEachCreated(long organizationId, Instant from, Instant to, int maxRows, Consumer<HistoricalPayment> sink);

    record Velocity(long count, BigDecimal amount) {
    }

    record HistoricalPayment(String reference, String customerRef, BigDecimal amount, String currency, String country,
                             int riskScore, Instant createdAt) {
    }
}
