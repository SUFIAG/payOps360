package com.payops.billing.application.port.input;

import com.payops.billing.domain.ZatcaDocument;
import com.payops.billing.domain.ZatcaEnvironment;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** ZATCA phase 2: onboarding of the platform's EGS unit, signing, clearance and reporting. */
public interface ZatcaUseCase {

    record Status(boolean onboarded, ZatcaEnvironment environment, String egsStatus, String egsSerial, long icv,
                  Instant activatedAt, Instant certificateExpiresAt, String detail,
                  Map<ZatcaDocument.Status, Long> documents, List<DocumentView> rejected) {
    }

    record DocumentView(long invoiceId, long icv, String uuid, String invoiceHash, String status, List<String> warnings,
                        List<String> errors, int attempts, Instant submittedAt, String qrTlv) {
        public static DocumentView of(ZatcaDocument d) {
            return new DocumentView(d.invoiceId(), d.icv(), d.uuid().toString(), d.invoiceHash(), d.status().name(),
                    d.warnings(), d.errors(), d.attempts(), d.submittedAt(), d.qrTlv());
        }
    }

    /** Operator only. */
    Status status(Actor actor);

    /** Operator only: new key and CSR, compliance CSID with the OTP from the FATOORA portal, compliance checks, production CSID. */
    Status onboard(Actor actor, ZatcaEnvironment environment, String otp, RequestContext context);

    /** Operator only: submit a pending or rejected document again now. */
    DocumentView resubmit(Actor actor, long invoiceId, RequestContext context);

    /** Signs invoices issued since onboarding, in issue order. Returns the number signed. */
    int signPending();

    /** Clears or reports due documents. Returns the number submitted. */
    int submitDue();

    /** The tenant's own document (status and QR), if the invoice was signed. */
    java.util.Optional<DocumentView> document(long organizationId, long invoiceId);

    /** The XML to give the buyer (the cleared one for standard invoices). */
    java.util.Optional<String> xml(long organizationId, long invoiceId);
}
