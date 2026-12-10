package com.payops.refund.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.payment.domain.Money;
import com.payops.payment.domain.PaymentStatus;
import com.payops.refund.application.port.input.DisputeUseCase;
import com.payops.refund.application.port.output.DisputeRepository;
import com.payops.refund.application.port.output.PaymentAccess;
import com.payops.refund.application.port.output.PaymentAccess.PaymentFacts;
import com.payops.refund.domain.Dispute;
import com.payops.refund.domain.DisputeStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional
public class DisputeService implements DisputeUseCase {

    private final DisputeRepository disputes;
    private final PaymentAccess payments;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public PageResult<Dispute> search(long organizationId, DisputeStatus status, PageQuery page) {
        return disputes.search(organizationId, status, page);
    }

    @Override
    @Transactional(readOnly = true)
    public Dispute get(long organizationId, long id) {
        return load(organizationId, id);
    }

    @Override
    public Dispute open(Actor actor, OpenCommand command, RequestContext context) {
        long org = actor.organizationId();
        PaymentFacts payment = payments.find(org, command.paymentReference())
                .orElseThrow(() -> new NotFoundException("Payment", command.paymentReference()));
        if (payment.status() != PaymentStatus.SETTLED) {
            throw new DomainException("PAYMENT_NOT_DISPUTABLE",
                    "Disputes can only be opened on settled payments; this payment is " + payment.status());
        }
        BigDecimal amount = command.amount() == null ? payment.amount()
                : new Money(command.amount(), payment.currency()).amount();
        if (amount.compareTo(payment.amount()) > 0) {
            throw new DomainException("DISPUTE_EXCEEDS_PAYMENT", "A dispute cannot exceed the payment amount");
        }
        String reasonCode = command.reasonCode() == null ? "" : command.reasonCode().trim();
        if (reasonCode.isEmpty() || reasonCode.length() > 100) {
            throw new DomainException("INVALID_REASON_CODE", "Reason code must be 1 to 100 characters");
        }
        Dispute saved = disputes.insert(Dispute.open(org, payment.reference(), null, reasonCode, amount,
                payment.currency(), command.dueBy(), String.valueOf(actor.userId()), clock.instant()));
        audit(actor, AuditAction.DISPUTE_OPENED, saved, context, Map.of("reasonCode", reasonCode,
                "amount", amount.toPlainString()));
        return saved;
    }

    @Override
    public Dispute submitEvidence(Actor actor, long id, String note, RequestContext context) {
        Dispute updated = disputes.update(load(actor.organizationId(), id).submitEvidence(note, clock.instant()));
        audit(actor, AuditAction.DISPUTE_EVIDENCE_SUBMITTED, updated, context,
                Map.of("length", String.valueOf(note.length())));
        return updated;
    }

    @Override
    public Dispute resolve(Actor actor, long id, DisputeStatus outcome, RequestContext context) {
        Dispute resolved = load(actor.organizationId(), id).resolve(outcome, clock.instant());
        resolved = disputes.update(applyOutcome(actor, resolved, context));
        audit(actor, AuditAction.DISPUTE_RESOLVED, resolved, context, Map.of("outcome", outcome.name()));
        return resolved;
    }

    /** A dispute reported by the provider. Idempotent per external dispute id. */
    public void providerOpened(long org, String paymentReference, String externalId, String reasonCode,
                               BigDecimal amount, String currency, Instant dueBy) {
        if (disputes.findByExternalId(org, externalId).isPresent()) {
            return;
        }
        Dispute saved = disputes.insert(Dispute.open(org, paymentReference, externalId,
                reasonCode == null || reasonCode.isBlank() ? "unspecified" : truncate(reasonCode, 100),
                amount, currency, dueBy, "provider", clock.instant()));
        audit(Actor.system(org), AuditAction.DISPUTE_OPENED, saved, RequestContext.internal(),
                Map.of("externalId", externalId, "reasonCode", saved.reasonCode()));
    }

    /** The provider closed a dispute; opens it first if the opening event never arrived. */
    public void providerClosed(long org, String paymentReference, String externalId, String reasonCode,
                               BigDecimal amount, String currency, boolean won) {
        Optional<Dispute> known = disputes.findByExternalId(org, externalId);
        if (known.isEmpty()) {
            providerOpened(org, paymentReference, externalId, reasonCode, amount, currency, null);
            known = disputes.findByExternalId(org, externalId);
        }
        Dispute dispute = known.orElseThrow();
        if (!dispute.status().isOpen()) {
            return;
        }
        Actor system = Actor.system(org);
        DisputeStatus outcome = won ? DisputeStatus.WON : DisputeStatus.LOST;
        Dispute resolved = disputes.update(applyOutcome(system, dispute.resolve(outcome, clock.instant()),
                RequestContext.internal()));
        audit(system, AuditAction.DISPUTE_RESOLVED, resolved, RequestContext.internal(),
                Map.of("outcome", outcome.name(), "externalId", externalId));
    }

    /** A lost or accepted dispute charges the payment back when the state machine allows it. */
    private Dispute applyOutcome(Actor actor, Dispute dispute, RequestContext context) {
        if (!dispute.status().isLoss()) {
            return dispute;
        }
        Optional<PaymentFacts> payment = payments.find(dispute.organizationId(), dispute.paymentReference());
        if (payment.isEmpty()) {
            return dispute.withResolutionNote("Payment not found; status not changed");
        }
        PaymentStatus current = payment.get().status();
        if (!current.canTransitionTo(PaymentStatus.CHARGEBACK)) {
            return dispute.withResolutionNote("Payment is " + current + "; it could not be marked CHARGEBACK");
        }
        payments.transition(actor, dispute.paymentReference(), PaymentStatus.CHARGEBACK,
                "Dispute " + dispute.id() + " " + dispute.status(), context);
        return dispute.withResolutionNote("Payment marked CHARGEBACK");
    }

    private Dispute load(long org, long id) {
        return disputes.findById(org, id).orElseThrow(() -> new NotFoundException("Dispute", id));
    }

    private void audit(Actor actor, AuditAction action, Dispute dispute, RequestContext context,
                       Map<String, String> details) {
        Map<String, String> all = new HashMap<>(details);
        all.put("payment", dispute.paymentReference());
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.isSystem() ? null : actor.userId(),
                actor.email(), action, "DISPUTE", String.valueOf(dispute.id()), AuditOutcome.SUCCESS,
                context.ipAddress(), context.userAgent(), all, clock.instant()));
    }

    private static String truncate(String value, int max) {
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }
}
