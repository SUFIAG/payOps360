package com.payops.billing.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * A tax invoice or credit note for the platform's subscription fee. Amounts are minor units.
 * {@code originalInvoiceId} is set on credit notes only.
 */
public record Invoice(Long id, long organizationId, String number, Kind kind, Type invoiceType, Status status,
                      YearMonth period, Long originalInvoiceId, String currency, long subtotalMinor, long vatMinor,
                      long totalMinor, List<Statement.Line> lines, Party seller, Party buyer, Instant issuedAt,
                      LocalDate supplyDate, LocalDate dueDate, String qrTlv, Instant paidAt, String paymentReference,
                      Instant voidedAt, String voidReason) {

    public enum Kind { INVOICE, CREDIT_NOTE }

    /** STANDARD (B2B, buyer VAT number known) or SIMPLIFIED. */
    public enum Type { STANDARD, SIMPLIFIED }

    public enum Status { ISSUED, PAID, VOIDED }

    public record Party(String name, String vatNumber, String crNumber, String address, String city,
                        String postalCode, String country, String email) {
    }

    public Invoice {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    public boolean overdue(LocalDate today) {
        return kind == Kind.INVOICE && status == Status.ISSUED && today.isAfter(dueDate);
    }
}
