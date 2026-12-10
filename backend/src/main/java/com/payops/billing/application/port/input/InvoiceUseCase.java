package com.payops.billing.application.port.input;

import com.payops.billing.domain.BillingProfile;
import com.payops.billing.domain.Invoice;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.util.List;
import java.util.Optional;

public interface InvoiceUseCase {

    List<Invoice> invoices(long organizationId);

    Invoice invoice(long organizationId, long id);

    Optional<BillingProfile> profile(long organizationId);

    BillingProfile saveProfile(Actor actor, BillingProfile profile, RequestContext context);

    boolean isPlatformOperator(long organizationId);

    // ---- platform operator only (the caller checks isPlatformOperator and runs in system data scope)

    List<Invoice> allInvoices(Invoice.Status status, int limit);

    Invoice markPaid(Actor actor, long invoiceId, String paymentReference, RequestContext context);

    /** Voids the invoice and issues a credit note for its full amount. Returns the credit note. */
    Invoice voidInvoice(Actor actor, long invoiceId, String reason, RequestContext context);

    List<RevenueMonth> revenue(int year);

    record RevenueMonth(String month, String currency, long invoicedMinor, long vatMinor, long creditedMinor,
                        long paidMinor, long outstandingMinor, int invoices) {
    }
}
