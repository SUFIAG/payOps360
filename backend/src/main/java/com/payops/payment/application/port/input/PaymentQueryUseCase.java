package com.payops.payment.application.port.input;

import com.payops.payment.domain.PaymentEvent;
import com.payops.payment.domain.PaymentSearchCriteria;
import com.payops.payment.domain.PaymentSort;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.util.List;
import java.util.Set;

public interface PaymentQueryUseCase {

    PaymentDetails get(long organizationId, String reference);

    default PageResult<PaymentView> search(long organizationId, PaymentSearchCriteria criteria, PageQuery page) {
        return search(organizationId, criteria, page, PaymentSort.NEWEST_FIRST);
    }

    PageResult<PaymentView> search(long organizationId, PaymentSearchCriteria criteria, PageQuery page,
                                   PaymentSort sort);

    /**
     * Every matching payment (up to {@code maxRows}), streamed to {@code sink} in sort order.
     * Audited as a data export.
     *
     * @return number of rows written
     */
    int export(com.payops.shared.application.Actor actor, PaymentSearchCriteria criteria, PaymentSort sort,
               int maxRows, java.util.function.Consumer<PaymentView> sink,
               com.payops.shared.application.RequestContext context);

    /** Payments created in [from, to), for usage metering. */
    long countCreated(long organizationId, java.time.Instant from, java.time.Instant to);

    /**
     * Payments currently in one of {@code statuses} whose status changed in [from, to), oldest
     * change first, optionally of one {@code currency} (null for all), streamed to {@code sink}
     * up to {@code maxRows}. Not audited: the calling export records its own audit entry.
     *
     * @return number of rows written
     */
    int forEachByStatusChange(long organizationId, Set<PaymentStatus> statuses, String currency,
                              java.time.Instant from, java.time.Instant to, int maxRows,
                              java.util.function.Consumer<PaymentView> sink);

    /** Resolves a provider code to its internal id within the tenant, if it exists. */
    java.util.Optional<Long> providerIdFor(long organizationId, String providerCode);

    record PaymentDetails(PaymentView payment, List<PaymentEvent> timeline, Set<PaymentStatus> allowedTransitions,
                          boolean retryable) {
    }
}
