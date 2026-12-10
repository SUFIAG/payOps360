package com.payops.aml.application.port.output;

import com.payops.aml.domain.MonitoredPayment;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Read-only view of payments for monitoring. Amounts are also given in SAR. */
public interface AmlPaymentSource {

    /** Payments of every tenant with {@code (updatedAt, id) > (afterAt, afterId)} and {@code updatedAt <= until}, in that order. */
    List<MonitoredPayment> changedSince(Instant afterAt, long afterId, Instant until, int limit);

    /** The customer's payments created in [from, to], oldest first, at most {@code limit}. */
    List<MonitoredPayment> customerPayments(long organizationId, String customerRef, Instant from, Instant to, int limit);

    /** Creation time of the customer's latest payment created before {@code before}, other than {@code excludeId}. */
    Optional<Instant> previousActivity(long organizationId, String customerRef, Instant before, long excludeId);

    /** "LIST_SOURCE:list_ref" of the payment's open or confirmed screening hits. */
    List<String> screeningHits(long organizationId, String paymentReference);

    List<MonitoredPayment> byReferences(long organizationId, Collection<String> references);
}
