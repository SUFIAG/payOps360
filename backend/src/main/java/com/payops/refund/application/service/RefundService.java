package com.payops.refund.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.payment.domain.Money;
import com.payops.payment.domain.PaymentStatus;
import com.payops.refund.application.port.input.ProviderCaseUseCase;
import com.payops.refund.application.port.input.RefundUseCase;
import com.payops.refund.application.port.output.PaymentAccess;
import com.payops.refund.application.port.output.PaymentAccess.PaymentFacts;
import com.payops.refund.application.port.output.RefundGateway;
import com.payops.refund.application.port.output.RefundRepository;
import com.payops.refund.domain.Refund;
import com.payops.refund.domain.RefundPolicy;
import com.payops.refund.domain.RefundStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Refunds with maker-checker. Approval runs in three steps so no database transaction is held
 * open while the provider is called: (1) mark APPROVED, (2) call the provider with a stable
 * idempotency key, (3) record the outcome. If step 3 never happens the refund stays APPROVED and
 * approving it again safely repeats the submission.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefundService implements RefundUseCase {

    static final String OUTSIDE_NOTE = "No active provider connection with an API key for this payment: recorded as "
            + "processed outside PayOps360. Execute the refund at the provider if it has not been done.";

    private final RefundRepository refunds;
    private final PaymentAccess payments;
    private final RefundGateway gateway;
    private final AuditTrail auditTrail;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public Refund request(Actor actor, String paymentReference, RequestCommand command, RequestContext context) {
        Refund saved = transactions.execute(tx -> {
            long org = actor.organizationId();
            refunds.lockPayment(org, paymentReference);
            PaymentFacts payment = payments.find(org, paymentReference)
                    .orElseThrow(() -> new NotFoundException("Payment", paymentReference));
            if (payment.status() != PaymentStatus.SETTLED) {
                throw new DomainException("PAYMENT_NOT_REFUNDABLE",
                        "Only settled payments can be refunded; this payment is " + payment.status());
            }
            if (command.currency() != null && !command.currency().isBlank()
                    && !command.currency().trim().toUpperCase(Locale.ROOT).equals(payment.currency())) {
                throw new DomainException("CURRENCY_MISMATCH", "A refund must be in the payment currency, "
                        + payment.currency());
            }
            BigDecimal amount = new Money(command.amount(), payment.currency()).amount();
            RefundPolicy.ensureWithinPayment(payment.amount(), refunds.forPayment(org, paymentReference), amount);
            return refunds.insert(Refund.request(org, paymentReference, amount, payment.currency(),
                    trim(command.reason()), actor.userId(), actor.email(), clock.instant()));
        });
        audit(actor, AuditAction.REFUND_REQUESTED, saved, context, Map.of("amount", saved.amount().toPlainString(),
                "currency", saved.currency()));
        return saved;
    }

    @Override
    public List<Refund> forPayment(long organizationId, String paymentReference) {
        return refunds.forPayment(organizationId, paymentReference);
    }

    @Override
    public PageResult<Refund> search(long organizationId, RefundStatus status, PageQuery page) {
        return refunds.search(organizationId, status, page);
    }

    @Override
    public Refund approve(Actor actor, long refundId, RequestContext context) {
        long org = actor.organizationId();
        // Step 1: decision.
        Refund approved = transactions.execute(tx -> {
            Refund refund = load(org, refundId);
            refunds.lockPayment(org, refund.paymentReference());
            refund = load(org, refundId);
            if (refund.status() == RefundStatus.APPROVED) {
                // Interrupted earlier submission: only the original approver may push it again.
                if (refund.approvedBy() == null || refund.approvedBy() != actor.userId()) {
                    throw new ConflictException("REFUND_NOT_PENDING", "Refund " + refundId + " is already approved");
                }
                return refund;
            }
            PaymentFacts payment = payment(org, refund.paymentReference());
            if (payment.status() != PaymentStatus.SETTLED) {
                throw new DomainException("PAYMENT_NOT_REFUNDABLE",
                        "The payment is no longer settled; it is " + payment.status());
            }
            Refund decided = refunds.update(refund.approve(actor.userId(), actor.email(), clock.instant()));
            audit(actor, AuditAction.REFUND_APPROVED, decided, context, Map.of("amount",
                    decided.amount().toPlainString(), "currency", decided.currency()));
            return decided;
        });

        // Step 2: provider call, outside any transaction.
        PaymentFacts payment = payment(org, approved.paymentReference());
        Optional<RefundGateway.Result> result;
        String failure = null;
        try {
            result = gateway.submit(org, payment.providerCode(), approved.paymentReference(), approved.amount(),
                    approved.currency(), "payops-refund-" + approved.id());
        } catch (RefundGateway.GatewayRejected e) {
            result = Optional.empty();
            failure = e.getMessage();
        }

        // Step 3: outcome.
        String failureReason = failure;
        Optional<RefundGateway.Result> outcome = result;
        Refund finished = transactions.execute(tx -> {
            Refund current = load(org, refundId);
            if (failureReason != null) {
                return refunds.update(current.failed(failureReason, clock.instant()));
            }
            if (outcome.isEmpty()) {
                return refunds.update(current.succeeded(null, OUTSIDE_NOTE, clock.instant()));
            }
            RefundGateway.Result submission = outcome.get();
            if (submission.succeeded()) {
                return refunds.update(current.succeeded(submission.externalRefundId(), "Confirmed by the provider",
                        clock.instant()));
            }
            return refunds.update(current.submitted(submission.externalRefundId(), clock.instant()));
        });
        if (finished.status() == RefundStatus.FAILED) {
            audit(actor, AuditAction.REFUND_FAILED, finished, context, Map.of("reason", finished.failureReason()));
        } else if (finished.status() == RefundStatus.SUCCEEDED) {
            transactions.executeWithoutResult(tx -> completed(actor, finished, context));
        }
        return finished;
    }

    @Override
    public Refund reject(Actor actor, long refundId, String reason, RequestContext context) {
        Refund rejected = transactions.execute(tx -> refunds.update(load(actor.organizationId(), refundId)
                .reject(actor.userId(), actor.email(), trim(reason), clock.instant())));
        audit(actor, AuditAction.REFUND_REJECTED, rejected, context,
                rejected.failureReason() == null ? Map.of() : Map.of("reason", rejected.failureReason()));
        return rejected;
    }

    /**
     * Applies a provider-confirmed refund (see {@link ProviderCaseUseCase#refundSucceeded}). Runs
     * inside the caller's transaction.
     */
    public void providerRefund(long org, String paymentReference, String externalRefundId, BigDecimal amount,
                        String currency, boolean cumulative) {
        refunds.lockPayment(org, paymentReference);
        Actor system = Actor.system(org);
        RequestContext context = RequestContext.internal();
        if (!cumulative && externalRefundId != null) {
            Optional<Refund> known = refunds.findByExternalId(org, externalRefundId);
            if (known.isPresent()) {
                Refund refund = known.get();
                if (refund.status() == RefundStatus.SUBMITTED || refund.status() == RefundStatus.APPROVED) {
                    completed(system, refunds.update(refund.succeeded(externalRefundId, "Confirmed by the provider",
                            clock.instant())), context);
                }
                return;
            }
            // Submitted without an id being returned yet: confirm the oldest in-flight one of that amount.
            Optional<Refund> inFlight = refunds.forPayment(org, paymentReference).stream()
                    .filter(r -> r.status() == RefundStatus.SUBMITTED && r.externalRefundId() == null
                            && r.amount().compareTo(amount) == 0)
                    .min(Comparator.comparing(Refund::createdAt));
            if (inFlight.isPresent()) {
                completed(system, refunds.update(inFlight.get().succeeded(externalRefundId, "Confirmed by the provider",
                        clock.instant())), context);
                return;
            }
            completed(system, refunds.insert(Refund.reportedByProvider(org, paymentReference, amount, currency,
                    externalRefundId, clock.instant())), context);
            return;
        }
        // Only the running total is known: confirm submitted refunds that fit, record the rest as outside.
        List<Refund> existing = refunds.forPayment(org, paymentReference);
        BigDecimal confirmed = RefundPolicy.succeeded(existing);
        List<Refund> submitted = existing.stream().filter(r -> r.status() == RefundStatus.SUBMITTED)
                .sorted(Comparator.comparing(Refund::createdAt)).toList();
        for (Refund refund : submitted) {
            if (confirmed.add(refund.amount()).compareTo(amount) > 0) {
                break;
            }
            confirmed = confirmed.add(refund.amount());
            completed(system, refunds.update(refund.succeeded(null, "Confirmed by the provider", clock.instant())),
                    context);
        }
        BigDecimal unexplained = amount.subtract(confirmed);
        if (unexplained.signum() > 0) {
            completed(system, refunds.insert(Refund.reportedByProvider(org, paymentReference, unexplained, currency,
                    null, clock.instant())), context);
        }
    }

    /** Audits a succeeded refund and moves the payment to REFUNDED once it is refunded in full. */
    private void completed(Actor actor, Refund refund, RequestContext context) {
        audit(actor, AuditAction.REFUND_COMPLETED, refund, context, Map.of("amount", refund.amount().toPlainString(),
                "currency", refund.currency()));
        Optional<PaymentFacts> payment = payments.find(refund.organizationId(), refund.paymentReference());
        if (payment.isEmpty()) {
            return;
        }
        List<Refund> all = refunds.forPayment(refund.organizationId(), refund.paymentReference());
        if (payment.get().status() == PaymentStatus.SETTLED
                && RefundPolicy.fullyRefunded(payment.get().amount(), all)) {
            payments.transition(actor, refund.paymentReference(), PaymentStatus.REFUNDED,
                    "Refunded in full", context);
        }
    }

    private Refund load(long org, long id) {
        return refunds.findById(org, id).orElseThrow(() -> new NotFoundException("Refund", id));
    }

    private PaymentFacts payment(long org, String reference) {
        return payments.find(org, reference).orElseThrow(() -> new NotFoundException("Payment", reference));
    }

    private void audit(Actor actor, AuditAction action, Refund refund, RequestContext context,
                       Map<String, String> details) {
        Map<String, String> all = new HashMap<>(details);
        all.put("payment", refund.paymentReference());
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.isSystem() ? null : actor.userId(),
                actor.email(), action, "REFUND", String.valueOf(refund.id()), AuditOutcome.SUCCESS,
                context.ipAddress(), context.userAgent(), all, clock.instant()));
    }

    static String trim(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }
}
