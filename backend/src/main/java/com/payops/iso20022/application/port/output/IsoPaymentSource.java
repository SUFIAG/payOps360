package com.payops.iso20022.application.port.output;

import com.payops.iso20022.domain.IsoPayment;
import com.payops.payment.domain.PaymentStatus;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Payments as seen by ISO 20022 exports (served by the payment module).
 */
public interface IsoPaymentSource {

    Optional<IsoPayment> byReference(long organizationId, String reference);

    /**
     * Payments in {@code statuses} whose status changed in [from, to), oldest first, up to
     * {@code maxRows}; {@code currency} null means all.
     *
     * @return rows delivered
     */
    int forEachByStatusChange(long organizationId, Set<PaymentStatus> statuses, String currency, Instant from,
                              Instant to, int maxRows, Consumer<IsoPayment> sink);
}
