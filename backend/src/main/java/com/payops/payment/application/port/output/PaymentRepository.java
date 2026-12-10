package com.payops.payment.application.port.output;

import com.payops.payment.domain.Payment;
import com.payops.payment.domain.PaymentEvent;
import com.payops.payment.domain.PaymentSearchCriteria;
import com.payops.payment.domain.PaymentSort;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository {

    /** Persists the aggregate together with its pending lifecycle events. */
    Payment save(Payment payment);

    Optional<Payment> findByReference(long organizationId, String reference);

    Optional<Payment> findByIdempotencyKey(long organizationId, String idempotencyKey);

    PageResult<Payment> search(long organizationId, PaymentSearchCriteria criteria, PageQuery page, PaymentSort sort);

    /** Streams up to {@code maxRows} matching payments in {@code sort} order (needs an open transaction). */
    void forEach(long organizationId, PaymentSearchCriteria criteria, PaymentSort sort, int maxRows,
                 java.util.function.Consumer<Payment> sink);

    /**
     * Streams up to {@code maxRows} payments currently in one of {@code statuses} whose status
     * changed in [from, to), oldest change first; {@code currency} null means all (needs an open transaction).
     */
    void forEachByStatusChange(long organizationId, java.util.Set<PaymentStatus> statuses, String currency,
                               Instant from, Instant to, int maxRows, java.util.function.Consumer<Payment> sink);

    /** Payments created in [from, to), for usage metering. */
    long countCreated(long organizationId, Instant from, Instant to);

    List<PaymentEvent> timeline(long paymentId);

    /** In-flight payments (any tenant) whose status has not changed since {@code before}. */
    List<Payment> findInStatusSince(PaymentStatus status, Instant before, int limit);
}
