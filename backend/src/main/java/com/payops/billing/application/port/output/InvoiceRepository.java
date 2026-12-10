package com.payops.billing.application.port.output;

import com.payops.billing.application.port.input.InvoiceUseCase.RevenueMonth;
import com.payops.billing.domain.BillingProfile;
import com.payops.billing.domain.Invoice;

import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

public interface InvoiceRepository {

    /** Next gap-free number of a series (e.g. INV-2026); the increment rolls back with the transaction. */
    long nextNumber(String series);

    Invoice insert(Invoice invoice);

    Optional<Invoice> find(long organizationId, long id);

    Optional<Invoice> findAny(long id);

    List<Invoice> list(long organizationId);

    List<Invoice> listAll(Invoice.Status status, int limit);

    void markPaid(long id, String reference);

    void markVoided(long id, String reason);

    /** Frozen statements with a positive total and no invoice: (organisation, month). */
    List<PendingStatement> statementsWithoutInvoice(int limit);

    Optional<BillingProfile> profile(long organizationId);

    void saveProfile(long organizationId, BillingProfile profile);

    String organizationName(long organizationId);

    List<RevenueMonth> revenue(int year);

    record PendingStatement(long organizationId, YearMonth month) {
    }
}
