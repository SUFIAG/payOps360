package com.payops.billing.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.billing.application.port.input.ZatcaUseCase;
import com.payops.billing.application.port.output.InvoiceRepository;
import com.payops.billing.application.port.output.PlatformOperator;
import com.payops.billing.application.port.output.ZatcaGateway;
import com.payops.billing.application.port.output.ZatcaRepository;
import com.payops.billing.application.port.output.ZatcaSigner;
import com.payops.billing.domain.Invoice;
import com.payops.billing.domain.Statement;
import com.payops.billing.domain.ZatcaDocument;
import com.payops.billing.domain.ZatcaEgs;
import com.payops.billing.domain.ZatcaEnvironment;
import com.payops.billing.domain.ZatcaInvoice;
import com.payops.identity.application.port.output.SecretCipher;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * ZATCA phase 2 for the platform's own invoices. The EGS unit is onboarded once by the platform
 * operator with an OTP from the FATOORA portal. From then on every invoice and credit note is signed
 * in issue order (counter and hash chain), then cleared (standard, B2B) or reported (simplified).
 * Transient failures are retried with backoff; a rejection is kept with ZATCA's messages for the
 * operator, who corrects the data and issues a credit note, as the regulation requires.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ZatcaService implements ZatcaUseCase {

    private static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");

    private final ZatcaRepository repository;
    private final InvoiceRepository invoices;
    private final ZatcaSigner signer;
    private final ZatcaGateway gateway;
    private final SecretCipher cipher;
    private final PlatformOperator operator;
    private final InvoiceSettings invoiceSettings;
    private final ZatcaSettings settings;
    private final AuditTrail auditTrail;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public Status status(Actor actor) {
        requireOperator(actor);
        Optional<ZatcaEgs> egs = repository.egs();
        List<DocumentView> rejected = repository.rejected(20).stream().map(DocumentView::of).toList();
        return egs.map(e -> new Status(e.active(), e.environment(), e.status().name(), e.egsSerial(), e.icv(),
                        e.activatedAt(), e.certificateExpiresAt(), e.detail(), repository.counts(), rejected))
                .orElseGet(() -> new Status(false, null, null, null, 0, null, null, null, repository.counts(), rejected));
    }

    @Override
    public Status onboard(Actor actor, ZatcaEnvironment environment, String otp, RequestContext context) {
        requireOperator(actor);
        if (environment == null || otp == null || !otp.matches("\\d{6}")) {
            throw new DomainException("ZATCA_OTP_INVALID", "Enter the 6-digit OTP from the FATOORA portal");
        }
        if (!invoiceSettings.sellerConfigured() || invoiceSettings.seller().crNumber() == null
                || settings.sellerAddress().buildingNumber() == null || settings.sellerAddress().district() == null) {
            throw new DomainException("ZATCA_SELLER_INCOMPLETE", "Configure the seller name, VAT number, CR number, "
                    + "building number and district before onboarding");
        }
        Optional<ZatcaEgs> current = repository.egs();
        if (current.isPresent() && current.get().active() && current.get().environment() == ZatcaEnvironment.PRODUCTION
                && environment != ZatcaEnvironment.PRODUCTION) {
            throw new ConflictException("ZATCA_ALREADY_LIVE", "The EGS unit is live in production");
        }
        Instant now = clock.instant();
        Invoice.Party seller = invoiceSettings.seller();
        String serial = "1-PayOps360|2-1.0|3-" + UUID.randomUUID();
        ZatcaSigner.KeyAndCsr key = signer.newKey(new ZatcaSigner.CsrProfile(environment, "PayOps360-EGS-1", serial,
                seller.name(), settings.branchName(), seller.vatNumber(), "1100",
                seller.city() == null ? "Riyadh" : seller.city(), settings.industry()));
        long icv = current.map(ZatcaEgs::icv).orElse(0L);
        String hash = current.map(ZatcaEgs::lastInvoiceHash).orElse(ZatcaEgs.INITIAL_HASH);
        ZatcaEgs egs = new ZatcaEgs(environment, ZatcaEgs.Status.ONBOARDING, serial, cipher.encrypt(key.privateKey()),
                key.csr(), null, null, null, null, null, null, null, icv, hash, null, null);
        try {
            ZatcaGateway.Csid compliance = gateway.complianceCsid(environment, key.csr(), otp);
            egs = with(egs, compliance, false, null);
            List<String> problems = complianceChecks(environment, key.privateKey(), compliance, now);
            if (!problems.isEmpty()) {
                throw new IllegalStateException("Compliance checks failed: " + String.join("; ", problems));
            }
            ZatcaGateway.Csid production = gateway.productionCsid(environment, compliance.token(), compliance.secret(),
                    compliance.requestId());
            egs = with(egs, production, true, signer.certificateExpiry(production.certificate()));
            egs = new ZatcaEgs(egs.environment(), ZatcaEgs.Status.ACTIVE, egs.egsSerial(), egs.privateKeyEncrypted(),
                    egs.csr(), egs.complianceRequestId(), egs.complianceTokenEncrypted(),
                    egs.complianceSecretEncrypted(), egs.productionTokenEncrypted(), egs.productionSecretEncrypted(),
                    egs.certificate(), egs.certificateExpiresAt(), egs.icv(), egs.lastInvoiceHash(),
                    current.map(ZatcaEgs::activatedAt).filter(a -> a != null).orElse(now), null);
            save(egs, now);
            audit(actor, AuditAction.ZATCA_ONBOARDED, "ZATCA_EGS", serial, context, AuditOutcome.SUCCESS,
                    Map.of("environment", environment.name()));
        } catch (RuntimeException e) {
            log.warn("ZATCA onboarding failed: {}", e.getMessage());
            ZatcaEgs failed = new ZatcaEgs(egs.environment(), ZatcaEgs.Status.FAILED, egs.egsSerial(),
                    egs.privateKeyEncrypted(), egs.csr(), egs.complianceRequestId(), egs.complianceTokenEncrypted(),
                    egs.complianceSecretEncrypted(), null, null, egs.certificate(), null, egs.icv(),
                    egs.lastInvoiceHash(), null, truncate(e.getMessage()));
            if (current.isEmpty() || !current.get().active()) {
                save(failed, now);
            }
            audit(actor, AuditAction.ZATCA_ONBOARDED, "ZATCA_EGS", serial, context, AuditOutcome.FAILURE,
                    Map.of("environment", environment.name(), "error", truncate(e.getMessage())));
            throw new DomainException("ZATCA_ONBOARDING_FAILED", truncate(e.getMessage()));
        }
        return status(actor);
    }

    private ZatcaEgs with(ZatcaEgs e, ZatcaGateway.Csid csid, boolean production, Instant expiry) {
        return production
                ? new ZatcaEgs(e.environment(), e.status(), e.egsSerial(), e.privateKeyEncrypted(), e.csr(),
                e.complianceRequestId(), e.complianceTokenEncrypted(), e.complianceSecretEncrypted(),
                cipher.encrypt(csid.token()), cipher.encrypt(csid.secret()), csid.certificate(), expiry, e.icv(),
                e.lastInvoiceHash(), e.activatedAt(), e.detail())
                : new ZatcaEgs(e.environment(), e.status(), e.egsSerial(), e.privateKeyEncrypted(), e.csr(),
                csid.requestId(), cipher.encrypt(csid.token()), cipher.encrypt(csid.secret()), null, null,
                csid.certificate(), null, e.icv(), e.lastInvoiceHash(), e.activatedAt(), e.detail());
    }

    /** The six document kinds of a "1100" unit, each signed with the compliance certificate and checked by ZATCA. */
    private List<String> complianceChecks(ZatcaEnvironment env, String key, ZatcaGateway.Csid csid, Instant now) {
        Invoice.Party seller = invoiceSettings.seller();
        Invoice.Party buyer = new Invoice.Party("Compliance Test Buyer LLC", "399999999900003", "1010010000",
                "Prince Sultan Street", "Riyadh", "12345", "SA", null);
        List<Statement.Line> lines = List.of(new Statement.Line("PLAN_FEE", 1, 100_00, 100_00));
        List<String> problems = new ArrayList<>();
        String pih = ZatcaEgs.INITIAL_HASH;
        long icv = 0;
        for (Invoice.Type type : Invoice.Type.values()) {
            for (int code : new int[]{ZatcaInvoice.INVOICE, ZatcaInvoice.CREDIT_NOTE, ZatcaInvoice.DEBIT_NOTE}) {
                boolean note = code != ZatcaInvoice.INVOICE;
                ZatcaInvoice doc = new ZatcaInvoice("CMP-" + (++icv), UUID.randomUUID(), code, type, now,
                        LocalDate.ofInstant(now, RIYADH), "SAR", ZatcaInvoice.lines(lines), 100_00, 15_00, 115_00,
                        seller, settings.sellerAddress(), buyer, note ? "CMP-1" : null,
                        note ? "Adjustment of the original invoice" : null, icv, pih);
                ZatcaSigner.Signed signed = signer.sign(doc, key, csid.certificate());
                pih = signed.invoiceHash();
                ZatcaGateway.Result r = gateway.complianceCheck(env, csid.token(), csid.secret(), signed.invoiceHash(),
                        doc.uuid().toString(), signed.xml());
                if (r.outcome() == ZatcaGateway.Outcome.REJECTED || r.outcome() == ZatcaGateway.Outcome.RETRY) {
                    problems.add(type + " " + code + ": " + String.join(", ", r.errors()));
                }
            }
        }
        return problems;
    }

    @Override
    public int signPending() {
        Optional<ZatcaEgs> egs = repository.egs();
        if (!settings.enabled() || egs.isEmpty() || !egs.get().active()) {
            return 0;
        }
        int signed = 0;
        for (Invoice invoice : repository.unsignedInvoices(egs.get().activatedAt(), 100)) {
            Boolean ok = transactions.execute(tx -> signOne(invoice));
            if (!Boolean.TRUE.equals(ok)) {
                break;
            }
            signed++;
        }
        return signed;
    }

    private boolean signOne(Invoice invoice) {
        ZatcaEgs egs = repository.lockEgs().filter(ZatcaEgs::active).orElse(null);
        if (egs == null || repository.document(invoice.id()).isPresent()) {
            return egs != null;
        }
        Instant now = clock.instant();
        boolean note = invoice.kind() == Invoice.Kind.CREDIT_NOTE;
        String original = note ? invoices.findAny(invoice.originalInvoiceId()).map(Invoice::number).orElse(null) : null;
        long icv = egs.icv() + 1;
        ZatcaInvoice doc = new ZatcaInvoice(invoice.number(), UUID.randomUUID(),
                note ? ZatcaInvoice.CREDIT_NOTE : ZatcaInvoice.INVOICE, invoice.invoiceType(), invoice.issuedAt(),
                invoice.supplyDate(), invoice.currency(), ZatcaInvoice.lines(invoice.lines()), invoice.subtotalMinor(),
                invoice.vatMinor(), invoice.totalMinor(), invoice.seller(), settings.sellerAddress(), invoice.buyer(),
                original, note ? "Cancellation of invoice " + original : null, icv, egs.lastInvoiceHash());
        ZatcaSigner.Signed signed = signer.sign(doc, cipher.decrypt(egs.privateKeyEncrypted()), egs.certificate());
        repository.insertDocument(new ZatcaDocument(invoice.id(), invoice.organizationId(), icv, doc.uuid(),
                signed.invoiceHash(), egs.lastInvoiceHash(), signed.xml(), signed.qrTlv(), ZatcaDocument.Status.PENDING,
                null, List.of(), List.of(), 0, now, now, null));
        save(new ZatcaEgs(egs.environment(), egs.status(), egs.egsSerial(), egs.privateKeyEncrypted(), egs.csr(),
                egs.complianceRequestId(), egs.complianceTokenEncrypted(), egs.complianceSecretEncrypted(),
                egs.productionTokenEncrypted(), egs.productionSecretEncrypted(), egs.certificate(),
                egs.certificateExpiresAt(), icv, signed.invoiceHash(), egs.activatedAt(), egs.detail()), now);
        return true;
    }

    @Override
    public int submitDue() {
        Optional<ZatcaEgs> egs = repository.egs();
        if (!settings.enabled() || egs.isEmpty() || !egs.get().active()) {
            return 0;
        }
        int submitted = 0;
        for (ZatcaDocument d : repository.dueDocuments(clock.instant(), 50)) {
            submit(egs.get(), d);
            submitted++;
        }
        return submitted;
    }

    private ZatcaDocument submit(ZatcaEgs egs, ZatcaDocument d) {
        String token = cipher.decrypt(egs.productionTokenEncrypted());
        String secret = cipher.decrypt(egs.productionSecretEncrypted());
        boolean standard = d.signedXml().contains("name=\"0100000\"");
        String uuid = d.uuid().toString();
        ZatcaGateway.Result r = standard
                ? gateway.clear(egs.environment(), token, secret, d.invoiceHash(), uuid, d.signedXml())
                : gateway.report(egs.environment(), token, secret, d.invoiceHash(), uuid, d.signedXml());
        boolean reportedInstead = false;
        if (r.outcome() == ZatcaGateway.Outcome.CLEARANCE_OFF) {
            r = gateway.report(egs.environment(), token, secret, d.invoiceHash(), uuid, d.signedXml());
            reportedInstead = true;
        }
        Instant now = clock.instant();
        int attempts = d.attempts() + 1;
        ZatcaDocument.Status status;
        Instant next = now;
        switch (r.outcome()) {
            case ACCEPTED, ACCEPTED_WITH_WARNINGS -> status = standard && !reportedInstead
                    ? ZatcaDocument.Status.CLEARED : ZatcaDocument.Status.REPORTED;
            case RETRY, CLEARANCE_OFF -> {
                status = attempts >= ZatcaDocument.MAX_ATTEMPTS ? ZatcaDocument.Status.REJECTED
                        : ZatcaDocument.Status.PENDING;
                next = now.plus(ZatcaDocument.backoff(attempts));
            }
            default -> status = ZatcaDocument.Status.REJECTED;
        }
        final ZatcaDocument.Status finalStatus = status;
        final ZatcaGateway.Result result = r;
        final Instant nextAt = next;
        transactions.executeWithoutResult(tx -> repository.updateSubmission(d.invoiceId(), finalStatus,
                result.clearedXml(), result.warnings(), result.errors(), attempts, nextAt, now));
        if (status == ZatcaDocument.Status.REJECTED) {
            Map<String, String> details = new LinkedHashMap<>();
            details.put("icv", String.valueOf(d.icv()));
            details.put("errors", truncate(String.join("; ", r.errors())));
            audit(Actor.system(d.organizationId()), AuditAction.ZATCA_SUBMISSION_REJECTED, "INVOICE",
                    String.valueOf(d.invoiceId()), null, AuditOutcome.FAILURE, details);
        }
        return repository.document(d.invoiceId()).orElse(d);
    }

    @Override
    public DocumentView resubmit(Actor actor, long invoiceId, RequestContext context) {
        requireOperator(actor);
        ZatcaEgs egs = repository.egs().filter(ZatcaEgs::active)
                .orElseThrow(() -> new ConflictException("ZATCA_NOT_ONBOARDED", "Onboard the EGS unit first"));
        ZatcaDocument d = repository.document(invoiceId).orElseThrow(() -> new NotFoundException("ZATCA document",
                String.valueOf(invoiceId)));
        if (d.status() == ZatcaDocument.Status.CLEARED || d.status() == ZatcaDocument.Status.REPORTED) {
            throw new ConflictException("ZATCA_ALREADY_ACCEPTED", "ZATCA already accepted this document");
        }
        audit(actor, AuditAction.ZATCA_RESUBMITTED, "INVOICE", String.valueOf(invoiceId), context,
                AuditOutcome.SUCCESS, Map.of("icv", String.valueOf(d.icv())));
        return DocumentView.of(submit(egs, d));
    }

    @Override
    public Optional<DocumentView> document(long organizationId, long invoiceId) {
        return repository.document(invoiceId).filter(d -> d.organizationId() == organizationId).map(DocumentView::of);
    }

    @Override
    public Optional<String> xml(long organizationId, long invoiceId) {
        return repository.document(invoiceId).filter(d -> d.organizationId() == organizationId)
                .map(ZatcaDocument::deliverableXml);
    }

    private void save(ZatcaEgs egs, Instant now) {
        transactions.executeWithoutResult(tx -> repository.saveEgs(egs, now));
    }

    private void requireOperator(Actor actor) {
        if (!operator.is(actor.organizationId())) {
            throw new ConflictException("NOT_PLATFORM_OPERATOR", "Only the platform operator organisation can manage ZATCA");
        }
    }

    private void audit(Actor actor, AuditAction action, String type, String id, RequestContext context,
                       AuditOutcome outcome, Map<String, String> details) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.isSystem() ? null : actor.userId(),
                actor.email(), action, type, id, outcome, context == null ? null : context.ipAddress(),
                context == null ? null : context.userAgent(), new LinkedHashMap<>(details), clock.instant()));
    }

    private static String truncate(String s) {
        return s == null ? "" : s.length() <= 1000 ? s : s.substring(0, 1000);
    }
}
