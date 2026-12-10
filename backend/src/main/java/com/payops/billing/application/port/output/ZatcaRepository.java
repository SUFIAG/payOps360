package com.payops.billing.application.port.output;

import com.payops.billing.domain.Invoice;
import com.payops.billing.domain.ZatcaDocument;
import com.payops.billing.domain.ZatcaEgs;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The EGS unit and the signed documents. Callers run in system data scope. */
public interface ZatcaRepository {

    Optional<ZatcaEgs> egs();

    /** The EGS row locked for the rest of the transaction (the hash chain moves one document at a time). */
    Optional<ZatcaEgs> lockEgs();

    void saveEgs(ZatcaEgs egs, Instant now);

    /** Invoices and credit notes issued at or after {@code since} that have no signed document yet, oldest first. */
    List<Invoice> unsignedInvoices(Instant since, int limit);

    void insertDocument(ZatcaDocument document);

    List<ZatcaDocument> dueDocuments(Instant now, int limit);

    void updateSubmission(long invoiceId, ZatcaDocument.Status status, String clearedXml, List<String> warnings,
                          List<String> errors, int attempts, Instant nextAttemptAt, Instant submittedAt);

    Optional<ZatcaDocument> document(long invoiceId);

    /** Counts per status, for the operator view. */
    java.util.Map<ZatcaDocument.Status, Long> counts();

    List<ZatcaDocument> rejected(int limit);
}
