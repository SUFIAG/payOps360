package com.payops.billing.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.billing.application.port.input.InvoiceIssuanceUseCase;
import com.payops.billing.application.port.input.InvoiceUseCase;
import com.payops.billing.application.port.output.BillingRepository;
import com.payops.billing.application.port.output.InvoiceRepository;
import com.payops.billing.application.port.output.PlatformOperator;
import com.payops.billing.domain.BillingProfile;
import com.payops.billing.domain.Invoice;
import com.payops.billing.domain.Statement;
import com.payops.billing.domain.ZatcaQr;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Issues a tax invoice for each frozen monthly statement, records payment, and cancels an invoice
 * only by a credit note. Numbers are gap-free per series and year. Issued documents never change.
 */
@Slf4j
@Service
@Transactional
public class InvoiceService implements InvoiceUseCase, InvoiceIssuanceUseCase {

    private static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");

    private final InvoiceRepository invoices;
    private final BillingRepository billing;
    private final PlatformOperator operator;
    private final InvoiceSettings settings;
    private final AuditTrail auditTrail;
    private final Clock clock;
    private final TransactionTemplate tx;

    public InvoiceService(InvoiceRepository invoices, BillingRepository billing, PlatformOperator operator,
                          InvoiceSettings settings, AuditTrail auditTrail, Clock clock,
                          PlatformTransactionManager txManager) {
        this.invoices = invoices;
        this.billing = billing;
        this.operator = operator;
        this.settings = settings;
        this.auditTrail = auditTrail;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
    }

    // ------------------------------------------------------------------ tenant

    @Override
    @Transactional(readOnly = true)
    public List<Invoice> invoices(long organizationId) {
        return invoices.list(organizationId);
    }

    @Override
    @Transactional(readOnly = true)
    public Invoice invoice(long organizationId, long id) {
        return invoices.find(organizationId, id).orElseThrow(() -> new NotFoundException("Invoice", id));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BillingProfile> profile(long organizationId) {
        return invoices.profile(organizationId);
    }

    @Override
    public BillingProfile saveProfile(Actor actor, BillingProfile profile, RequestContext context) {
        invoices.saveProfile(actor.organizationId(), profile);
        audit(actor, AuditAction.BILLING_PROFILE_CHANGED, "BILLING_PROFILE", String.valueOf(actor.organizationId()),
                context, Map.of("vatNumber", String.valueOf(profile.vatNumber())));
        return invoices.profile(actor.organizationId()).orElse(profile);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isPlatformOperator(long organizationId) {
        return operator.is(organizationId);
    }

    // ------------------------------------------------------------------ issuance (job, system scope)

    /** Each statement is issued in its own transaction, so one failure does not block the others. */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public int issuePending() {
        if (!settings.sellerConfigured()) {
            log.warn("Invoices not issued: payops.billing.seller.name and vat-number are not configured");
            return 0;
        }
        int issued = 0;
        for (InvoiceRepository.PendingStatement pending : invoices.statementsWithoutInvoice(500)) {
            try {
                Invoice invoice = tx.execute(s -> issue(pending.organizationId(), pending.month()));
                if (invoice != null) {
                    issued++;
                }
            } catch (RuntimeException e) {
                log.error("Could not issue the invoice of organisation {} for {}", pending.organizationId(),
                        pending.month(), e);
            }
        }
        return issued;
    }

    private Invoice issue(long org, YearMonth month) {
        Statement statement = billing.frozenStatement(org, month).orElse(null);
        if (statement == null || statement.totalMinor() <= 0) {
            return null;
        }
        Instant now = clock.instant();
        Invoice.Party buyer = invoices.profile(org).map(BillingProfile::asParty)
                .orElseGet(() -> new Invoice.Party(invoices.organizationName(org), null, null, null, null, null, null,
                        null));
        Invoice.Type type = buyer.vatNumber() == null ? Invoice.Type.SIMPLIFIED : Invoice.Type.STANDARD;
        String number = number("INV", now);
        LocalDate issueDay = LocalDate.ofInstant(now, RIYADH);
        Invoice invoice = invoices.insert(new Invoice(null, org, number, Invoice.Kind.INVOICE, type,
                Invoice.Status.ISSUED, month, null, statement.currency(), statement.subtotalMinor(),
                statement.vatMinor(), statement.totalMinor(), statement.lines(), settings.seller(), buyer, now,
                month.atEndOfMonth(), issueDay.plusDays(settings.paymentTermsDays()),
                ZatcaQr.encode(settings.seller().name(), settings.seller().vatNumber(), now, statement.totalMinor(),
                        statement.vatMinor()), null, null, null, null));
        audit(Actor.system(org), AuditAction.INVOICE_ISSUED, "INVOICE", number, null,
                Map.of("period", month.toString(), "totalMinor", String.valueOf(statement.totalMinor())));
        return invoice;
    }

    // ------------------------------------------------------------------ operator

    @Override
    @Transactional(readOnly = true)
    public List<Invoice> allInvoices(Invoice.Status status, int limit) {
        return invoices.listAll(status, Math.max(1, Math.min(limit, 500)));
    }

    @Override
    public Invoice markPaid(Actor actor, long invoiceId, String paymentReference, RequestContext context) {
        requireOperator(actor);
        Invoice invoice = invoices.findAny(invoiceId).orElseThrow(() -> new NotFoundException("Invoice", invoiceId));
        if (invoice.kind() != Invoice.Kind.INVOICE || invoice.status() != Invoice.Status.ISSUED) {
            throw new ConflictException("INVOICE_NOT_OPEN", "Invoice " + invoice.number() + " is " + invoice.status());
        }
        String ref = paymentReference == null || paymentReference.isBlank() ? null : paymentReference.strip();
        if (ref == null || ref.length() > 120) {
            throw new DomainException("PAYMENT_REFERENCE_REQUIRED", "A payment reference (max 120) is required");
        }
        invoices.markPaid(invoiceId, ref);
        audit(actor, AuditAction.INVOICE_PAID, "INVOICE", invoice.number(), context,
                Map.of("organizationId", String.valueOf(invoice.organizationId()), "reference", ref));
        return invoices.findAny(invoiceId).orElseThrow();
    }

    @Override
    public Invoice voidInvoice(Actor actor, long invoiceId, String reason, RequestContext context) {
        requireOperator(actor);
        Invoice original = invoices.findAny(invoiceId).orElseThrow(() -> new NotFoundException("Invoice", invoiceId));
        if (original.kind() != Invoice.Kind.INVOICE || original.status() == Invoice.Status.VOIDED) {
            throw new ConflictException("INVOICE_NOT_VOIDABLE", "Invoice " + original.number() + " cannot be voided");
        }
        String why = reason == null || reason.isBlank() ? null : reason.strip();
        if (why == null || why.length() > 500) {
            throw new DomainException("VOID_REASON_REQUIRED", "A reason (max 500) is required");
        }
        Instant now = clock.instant();
        invoices.markVoided(invoiceId, why);
        String number = number("CN", now);
        Invoice credit = invoices.insert(new Invoice(null, original.organizationId(), number,
                Invoice.Kind.CREDIT_NOTE, original.invoiceType(), Invoice.Status.ISSUED, original.period(),
                original.id(), original.currency(), original.subtotalMinor(), original.vatMinor(),
                original.totalMinor(), original.lines(), settings.sellerConfigured() ? settings.seller()
                : original.seller(), original.buyer(), now, original.supplyDate(), LocalDate.ofInstant(now, RIYADH),
                ZatcaQr.encode(original.seller().name(), original.seller().vatNumber(), now, original.totalMinor(),
                        original.vatMinor()), null, null, null, why));
        audit(actor, AuditAction.INVOICE_VOIDED, "INVOICE", original.number(), context,
                Map.of("organizationId", String.valueOf(original.organizationId()), "creditNote", number,
                        "reason", why));
        return credit;
    }

    @Override
    @Transactional(readOnly = true)
    public List<RevenueMonth> revenue(int year) {
        return invoices.revenue(year);
    }

    private void requireOperator(Actor actor) {
        if (!operator.is(actor.organizationId())) {
            throw new ConflictException("NOT_PLATFORM_OPERATOR",
                    "Only the platform operator organisation can manage invoices");
        }
    }

    private String number(String prefix, Instant at) {
        String series = prefix + "-" + LocalDate.ofInstant(at, RIYADH).getYear();
        return series + "-" + String.format("%06d", invoices.nextNumber(series));
    }

    private void audit(Actor actor, AuditAction action, String type, String id, RequestContext context,
                       Map<String, String> details) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.isSystem() ? null : actor.userId(),
                actor.email(), action, type, id, AuditOutcome.SUCCESS, context == null ? null : context.ipAddress(),
                context == null ? null : context.userAgent(), new LinkedHashMap<>(details), clock.instant()));
    }
}
