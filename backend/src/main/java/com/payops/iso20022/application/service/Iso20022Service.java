package com.payops.iso20022.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.iso20022.application.port.input.Iso20022UseCase;
import com.payops.iso20022.application.port.output.IsoPaymentSource;
import com.payops.iso20022.application.port.output.OrganizationTimeZone;
import com.payops.iso20022.domain.BankStatement;
import com.payops.iso20022.domain.IsoPayment;
import com.payops.iso20022.domain.TransactionStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class Iso20022Service implements Iso20022UseCase {

    private final IsoPaymentSource payments;
    private final OrganizationTimeZone timeZones;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    public StatusReport paymentStatus(long organizationId, String reference) {
        IsoPayment payment = payments.byReference(organizationId, reference)
                .orElseThrow(() -> new NotFoundException("Payment", reference));
        return new StatusReport(payment, TransactionStatus.of(payment.status(), payment.failureCode()),
                timeZones.of(organizationId), clock.instant());
    }

    @Override
    public StatementReport bankStatements(Actor actor, LocalDate from, LocalDate to, String currency,
                                          RequestContext context) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new DomainException("ISO_RANGE_INVALID", "'from' must be on or before 'to'.");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_STATEMENT_DAYS) {
            throw new DomainException("ISO_RANGE_INVALID",
                    "A statement covers at most " + MAX_STATEMENT_DAYS + " days.");
        }
        String ccy = currency == null || currency.isBlank() ? null : currency.trim().toUpperCase(Locale.ROOT);
        if (ccy != null && !ccy.matches("[A-Z]{3}")) {
            throw new DomainException("ISO_CURRENCY_INVALID", "Currency must be an ISO 4217 code.");
        }
        long org = actor.organizationId();
        ZoneId zone = timeZones.of(org);
        List<IsoPayment> rows = new ArrayList<>();
        int count = payments.forEachByStatusChange(org, BankStatement.BOOKED, ccy, from.atStartOfDay(zone).toInstant(),
                to.plusDays(1).atStartOfDay(zone).toInstant(), MAX_STATEMENT_ENTRIES + 1, rows::add);
        if (count > MAX_STATEMENT_ENTRIES) {
            throw new DomainException("ISO_STATEMENT_TOO_LARGE", "The period has more than " + MAX_STATEMENT_ENTRIES
                    + " entries. Choose a shorter period or one currency.");
        }
        List<BankStatement> statements = new ArrayList<>(BankStatement.of(rows, from, to, zone));
        if (ccy != null && statements.isEmpty()) {
            statements.add(new BankStatement(ccy, from, to, zone, List.of()));
        }
        auditTrail.record(new AuditEntry(org, actor.userId(), actor.email(), AuditAction.ISO20022_EXPORTED,
                "CAMT053", from + ".." + to, AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(),
                Map.of("currency", ccy == null ? "ALL" : ccy, "entries", String.valueOf(rows.size()),
                        "statements", String.valueOf(statements.size())), clock.instant()));
        return new StatementReport(org, statements, zone, clock.instant());
    }
}
