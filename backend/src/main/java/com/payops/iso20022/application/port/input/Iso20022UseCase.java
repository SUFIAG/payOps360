package com.payops.iso20022.application.port.input;

import com.payops.iso20022.domain.BankStatement;
import com.payops.iso20022.domain.IsoPayment;
import com.payops.iso20022.domain.TransactionStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * ISO 20022 views of payments: a pacs.002 status report per payment and camt.053 statements
 * of booked movements.
 */
public interface Iso20022UseCase {

    int MAX_STATEMENT_DAYS = 31;
    int MAX_STATEMENT_ENTRIES = 50_000;

    /** @throws com.payops.shared.domain.NotFoundException when the payment does not exist in the tenant */
    StatusReport paymentStatus(long organizationId, String reference);

    /**
     * Booked movements (SETTLED, REFUNDED, CHARGEBACK) whose status changed between {@code from}
     * and {@code to} (inclusive days in the organisation's time zone), one statement per currency
     * or only {@code currency}. Audited as ISO20022_EXPORTED.
     *
     * @throws com.payops.shared.domain.DomainException ISO_RANGE_INVALID, ISO_CURRENCY_INVALID or
     *                                                  ISO_STATEMENT_TOO_LARGE (more than 50,000 entries)
     */
    StatementReport bankStatements(Actor actor, LocalDate from, LocalDate to, String currency, RequestContext context);

    record StatusReport(IsoPayment payment, TransactionStatus status, ZoneId zone, Instant generatedAt) {
    }

    record StatementReport(long organizationId, List<BankStatement> statements, ZoneId zone, Instant generatedAt) {
    }
}
