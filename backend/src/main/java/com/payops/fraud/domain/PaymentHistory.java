package com.payops.fraud.domain;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * The customer's earlier payments, as the velocity rules need them. Implementations answer from
 * an indexed query (live evaluation) or from memory (backtests). The payment being evaluated is
 * never included.
 */
public interface PaymentHistory {

    /** Number of earlier payments of the customer within {@code window} before the payment. */
    long countWithin(Duration window);

    /** Sum of earlier payments of the customer within {@code window}, in the payment's currency only. */
    BigDecimal amountWithin(Duration window);

    /** True when the customer has no earlier payment at all. */
    boolean isNewCustomer();

    /** No history (every customer is new, no velocity). */
    PaymentHistory NONE = new PaymentHistory() {
        @Override
        public long countWithin(Duration window) {
            return 0;
        }

        @Override
        public BigDecimal amountWithin(Duration window) {
            return BigDecimal.ZERO;
        }

        @Override
        public boolean isNewCustomer() {
            return true;
        }
    };
}
