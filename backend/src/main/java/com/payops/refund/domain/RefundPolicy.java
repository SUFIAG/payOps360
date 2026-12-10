package com.payops.refund.domain;

import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.util.Collection;

/** Amount rules shared by operator refunds. */
public final class RefundPolicy {

    private RefundPolicy() {
    }

    /** Sum of refunds that still claim part of the payment (everything but rejected and failed). */
    public static BigDecimal committed(Collection<Refund> refunds) {
        return refunds.stream().filter(r -> r.status().countsTowardsPayment()).map(Refund::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public static BigDecimal succeeded(Collection<Refund> refunds) {
        return refunds.stream().filter(r -> r.status() == RefundStatus.SUCCEEDED).map(Refund::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Rejects a new refund that would take the refunded total above the payment amount. */
    public static void ensureWithinPayment(BigDecimal paymentAmount, Collection<Refund> existing, BigDecimal amount) {
        BigDecimal remaining = paymentAmount.subtract(committed(existing));
        if (amount.compareTo(remaining) > 0) {
            throw new DomainException("REFUND_EXCEEDS_PAYMENT", "Only " + remaining.max(BigDecimal.ZERO).toPlainString()
                    + " of the payment remains refundable");
        }
    }

    public static boolean fullyRefunded(BigDecimal paymentAmount, Collection<Refund> refunds) {
        return succeeded(refunds).compareTo(paymentAmount) >= 0;
    }
}
