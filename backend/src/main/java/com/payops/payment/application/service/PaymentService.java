package com.payops.payment.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.payment.application.port.input.PaymentCommandUseCase;
import com.payops.payment.application.port.input.PaymentQueryUseCase;
import com.payops.payment.application.port.input.PaymentView;
import com.payops.payment.application.port.input.StuckPaymentDetectionUseCase;
import com.payops.payment.application.port.output.CounterpartyScreeningPort;
import com.payops.payment.application.port.output.FraudCheckPort;
import com.payops.payment.application.port.output.PaymentRepository;
import com.payops.payment.application.port.output.PaymentSignalPort;
import com.payops.payment.application.port.output.ProviderDirectory;
import com.payops.payment.application.port.output.ProviderRoutingPort;
import com.payops.payment.application.port.output.RiskScoringPort;
import com.payops.payment.domain.FraudVerdict;
import com.payops.payment.domain.Money;
import com.payops.payment.domain.Payment;
import com.payops.payment.domain.PaymentFraudDecision;
import com.payops.payment.domain.PaymentScreeningStatus;
import com.payops.payment.domain.PaymentSearchCriteria;
import com.payops.payment.domain.PaymentSort;
import com.payops.payment.domain.PaymentStatus;
import com.payops.payment.domain.RiskAssessment;
import com.payops.shared.application.Actor;
import com.payops.shared.application.LiveEventPublisher;
import com.payops.shared.application.MerchantEventPublisher;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class PaymentService implements PaymentCommandUseCase, PaymentQueryUseCase, StuckPaymentDetectionUseCase {

    private static final int STUCK_BATCH = 500;

    private final PaymentRepository payments;
    private final ProviderDirectory providers;
    private final RiskScoringPort riskScoring;
    private final PaymentSignalPort signals;
    private final LiveEventPublisher liveEvents;
    private final MerchantEventPublisher merchantEvents;
    private final AuditTrail auditTrail;
    private final PaymentSettings settings;
    private final CounterpartyScreeningPort screening;
    private final Clock clock;
    /** Optional, so the constructor stays stable; without a routing module AUTO payments are rejected. */
    private ProviderRoutingPort providerRouting = ProviderRoutingPort.UNAVAILABLE;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProviderRouting(ProviderRoutingPort providerRouting) {
        this.providerRouting = providerRouting == null ? ProviderRoutingPort.UNAVAILABLE : providerRouting;
    }
    private FraudCheckPort fraudCheck = FraudCheckPort.NONE;

    // ---------------------------------------------------------------- commands

    @Override
    public IngestResult ingest(Actor actor, IngestCommand command, RequestContext context) {
        String fingerprint = command.idempotencyKey() == null ? null : command.fingerprint();
        if (command.idempotencyKey() != null) {
            Optional<Payment> existing = payments.findByIdempotencyKey(actor.organizationId(), command.idempotencyKey());
            if (existing.isPresent()) {
                String stored = existing.get().requestFingerprint();
                if (stored != null && !stored.equals(fingerprint)) {
                    throw new DomainException("IDEMPOTENCY_KEY_REUSED",
                            "This Idempotency-Key was already used with a different request");
                }
                return new IngestResult(view(existing.get()), true);
            }
        }
        // Smart routing: no provider code (or "AUTO") lets the routing module choose one.
        ProviderRoutingPort.Route route = ProviderRoutingPort.isAuto(command.providerCode())
                ? providerRouting.route(new ProviderRoutingPort.RouteRequest(actor.organizationId(), command.amount(),
                command.currency(), command.method(), command.country(), command.customerRef(),
                firstNonBlank(command.idempotencyKey(), command.merchantReference(), command.customerRef()),
                command.initialOutcome() == PaymentStatus.FAILED ? command.failureCode() : null))
                : null;
        String providerCode = route != null ? route.providerCode() : command.providerCode();
        ProviderDirectory.ProviderRef provider = providers.findByCode(actor.organizationId(), providerCode)
                .orElseThrow(() -> new NotFoundException("Provider", providerCode));
        if (!provider.active()) {
            throw new DomainException("PROVIDER_INACTIVE", "Provider '" + provider.code() + "' is not active");
        }

        Instant now = clock.instant();
        Payment payment = Payment.initiate(actor.organizationId(), command.idempotencyKey(), fingerprint,
                command.merchantReference(),
                new Money(command.amount(), command.currency()), provider.id(), command.customerRef(), command.method(),
                command.cardLast4(), command.country(), actor.email(), now);

        RiskAssessment risk = riskScoring.assess(new RiskScoringPort.RiskInput(actor.organizationId(),
                payment.customerRef(), payment.money().amount(), payment.money().currency(), payment.method(),
                payment.country(), provider.id(), now));
        payment.assessRisk(risk);

        // Fraud rules run right after risk scoring. They are enforced only on payments that are
        // still pending at the provider (no outcome reported yet); for reported outcomes the
        // verdict is recorded but the provider's outcome stands.
        FraudVerdict fraud = checkFraud(actor, payment, command, risk, now);
        payment.recordFraud(fraud);
        // After a failover the reported outcome belonged to the previous provider: the payment is pending again.
        PaymentStatus reported = route != null && route.failedOver() ? null : command.initialOutcome();
        boolean pending = reported == null || reported == PaymentStatus.INITIATED;
        if (pending && fraud != null && fraud.decision() == PaymentFraudDecision.BLOCK) {
            payment.transitionTo(PaymentStatus.FAILED, "Blocked by fraud rules", Payment.FRAUD_BLOCKED,
                    abbreviate("Blocked by fraud rules: " + String.join("; ", fraud.reasons()), 500), null,
                    actor.email(), now);
        } else if (pending && fraud != null && fraud.decision() == PaymentFraudDecision.REVIEW) {
            payment.holdForFraudReview(now);
        } else if (!pending) {
            applyOutcome(payment, reported, command.failureCode(), command.failureMessage(),
                    command.latencyMs(), actor.email(), now);
        }

        CounterpartyScreeningPort.Outcome screened = screen(payment, command.counterpartyName());

        Payment saved = payments.save(payment);
        if (route != null) {
            providerRouting.recordRouted(actor, route.decisionId(), saved.reference(), context);
        }
        PaymentView view = PaymentView.of(saved, provider);
        emit(actor.organizationId(), "payment.created", view);
        if (risk.level() == RiskAssessment.RiskLevel.CRITICAL) {
            signals.highRiskPayment(actor.organizationId(), provider.id(), view);
        }
        if (screened != null && screened.hits() > 0) {
            signals.screeningHit(actor.organizationId(), provider.id(), view, screened.summary());
        }
        if (!actor.isSystem()) {
            audit(actor, AuditAction.PAYMENT_CREATED, saved, context, Map.of("status", saved.status().name()));
        }
        return new IngestResult(view, false);
    }

    @Override
    public PaymentView changeStatus(Actor actor, String reference, StatusChangeCommand command, RequestContext context) {
        Payment payment = load(actor.organizationId(), reference);
        PaymentStatus from = payment.status();
        payment.transitionTo(command.status(), reasonOr(command.reason(), "Status updated"), command.failureCode(),
                command.failureMessage(), command.latencyMs(), actor.email(), clock.instant());
        PaymentView view = view(payments.save(payment));
        emit(actor.organizationId(), "payment.updated", view);
        if (!actor.isSystem()) {
            audit(actor, AuditAction.PAYMENT_STATUS_CHANGED, payment, context,
                    Map.of("from", from.name(), "to", command.status().name()));
        }
        return view;
    }

    @Override
    public PaymentView retry(Actor actor, String reference, RequestContext context) {
        Payment payment = load(actor.organizationId(), reference);
        if (!payment.canRetry()) {
            throw new DomainException("NOT_RETRYABLE", "Only failed payments below the retry limit can be retried");
        }
        return changeStatus(actor, reference, new StatusChangeCommand(PaymentStatus.RETRY_PENDING,
                "Retry requested by operator", null, null, null), context);
    }

    @Override
    public ScreeningDecisionResult applyScreeningDecision(Actor actor, String reference, boolean confirmedMatch,
                                                          RequestContext context) {
        Payment payment = load(actor.organizationId(), reference);
        PaymentStatus from = payment.status();
        String note;
        if (confirmedMatch) {
            payment.recordScreening(PaymentScreeningStatus.CONFIRMED_MATCH);
            PaymentStatus stop = !from.isInFlight() ? null
                    : from.canTransitionTo(PaymentStatus.CANCELLED) ? PaymentStatus.CANCELLED
                    : from.canTransitionTo(PaymentStatus.FAILED) ? PaymentStatus.FAILED : null;
            if (stop != null) {
                payment.transitionTo(stop, "Sanctions screening match confirmed", "SANCTIONS_MATCH",
                        "Counterparty confirmed as a sanctions match", null, actor.email(), clock.instant());
                note = "Payment moved from " + from + " to " + stop;
            } else {
                note = "Payment is " + from + " and cannot be stopped from this state; status left unchanged";
            }
        } else if (payment.screeningStatus() == PaymentScreeningStatus.POTENTIAL_MATCH) {
            payment.recordScreening(PaymentScreeningStatus.CLEAR);
            note = "Screening status cleared";
        } else {
            note = "Screening status left unchanged";
        }
        PaymentView view = view(payments.save(payment));
        emit(actor.organizationId(), "payment.updated", view);
        boolean changed = payment.status() != from;
        if (changed) {
            audit(actor, AuditAction.PAYMENT_STATUS_CHANGED, payment, context,
                    Map.of("from", from.name(), "to", payment.status().name(), "reason", "SANCTIONS_MATCH"));
        }
        return new ScreeningDecisionResult(view, changed, note);
    }

    @Override
    public FraudHoldResult resolveFraudHold(Actor actor, String reference, boolean approve, String note,
                                            RequestContext context) {
        Payment payment = load(actor.organizationId(), reference);
        PaymentStatus from = payment.status();
        Instant now = clock.instant();
        boolean wasHeld = payment.releaseFraudHold(now);
        String outcome;
        if (approve) {
            outcome = wasHeld ? "Fraud hold released; the payment continues from " + from
                    : "Payment was not held; status left unchanged";
        } else if (from.canTransitionTo(PaymentStatus.FAILED)) {
            payment.transitionTo(PaymentStatus.FAILED, "Declined by fraud review", Payment.FRAUD_DECLINED,
                    abbreviate("Declined by fraud review: " + (note == null ? "" : note), 500), null,
                    actor.email(), now);
            outcome = "Payment moved from " + from + " to FAILED";
        } else {
            outcome = "Payment is " + from + " and cannot be failed from this state; status left unchanged";
        }
        PaymentView view = view(payments.save(payment));
        emit(actor.organizationId(), "payment.updated", view);
        boolean changed = payment.status() != from;
        if (changed) {
            audit(actor, AuditAction.PAYMENT_STATUS_CHANGED, payment, context,
                    Map.of("from", from.name(), "to", payment.status().name(), "reason", Payment.FRAUD_DECLINED));
        }
        return new FraudHoldResult(view, changed, outcome);
    }

    /** Optional: without a fraud module every payment is left unevaluated. */
    @Autowired(required = false)
    public void setFraudCheck(FraudCheckPort fraudCheck) {
        this.fraudCheck = fraudCheck == null ? FraudCheckPort.NONE : fraudCheck;
    }

    // ----------------------------------------------------------------- queries

    @Override
    @Transactional(readOnly = true)
    public PaymentDetails get(long organizationId, String reference) {
        Payment payment = load(organizationId, reference);
        return new PaymentDetails(view(payment), payments.timeline(payment.id()),
                payment.status().allowedTransitions(), payment.canRetry());
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<PaymentView> search(long organizationId, PaymentSearchCriteria criteria, PageQuery page,
                                          PaymentSort sort) {
        Map<Long, ProviderDirectory.ProviderRef> cache = new HashMap<>();
        return payments.search(organizationId, criteria, page, sort).map(p -> PaymentView.of(p,
                cache.computeIfAbsent(p.providerId(), id -> providers.findById(organizationId, id).orElse(null))));
    }

    @Override
    @Transactional(readOnly = true)
    public int export(Actor actor, PaymentSearchCriteria criteria, PaymentSort sort, int maxRows,
                      Consumer<PaymentView> sink, RequestContext context) {
        long organizationId = actor.organizationId();
        Map<Long, ProviderDirectory.ProviderRef> cache = new HashMap<>();
        int[] rows = {0};
        payments.forEach(organizationId, criteria, sort, maxRows, p -> {
            sink.accept(PaymentView.of(p,
                    cache.computeIfAbsent(p.providerId(), id -> providers.findById(organizationId, id).orElse(null))));
            rows[0]++;
        });
        auditTrail.record(new AuditEntry(organizationId, actor.userId(), actor.email(), AuditAction.DATA_EXPORTED,
                "PAYMENT", null, AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(),
                Map.of("rows", String.valueOf(rows[0]), "sort", sort.field() + (sort.ascending() ? " asc" : " desc"),
                        "truncated", String.valueOf(rows[0] >= maxRows)), clock.instant()));
        return rows[0];
    }

    @Override
    @Transactional(readOnly = true)
    public int forEachByStatusChange(long organizationId, java.util.Set<PaymentStatus> statuses, String currency,
                                     Instant from, Instant to, int maxRows, Consumer<PaymentView> sink) {
        Map<Long, ProviderDirectory.ProviderRef> cache = new HashMap<>();
        int[] rows = {0};
        payments.forEachByStatusChange(organizationId, statuses, currency, from, to, maxRows, p -> {
            sink.accept(PaymentView.of(p,
                    cache.computeIfAbsent(p.providerId(), id -> providers.findById(organizationId, id).orElse(null))));
            rows[0]++;
        });
        return rows[0];
    }

    @Override
    @Transactional(readOnly = true)
    public long countCreated(long organizationId, Instant from, Instant to) {
        return payments.countCreated(organizationId, from, to);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> providerIdFor(long organizationId, String providerCode) {
        return providers.findByCode(organizationId, providerCode).map(ProviderDirectory.ProviderRef::id);
    }

    // ------------------------------------------------------------- monitoring

    @Override
    public int detectStuckPayments() {
        Instant now = clock.instant();
        Map<Long, Integer> flaggedPerTenant = new HashMap<>();
        for (Map.Entry<PaymentStatus, Duration> threshold : settings.stuckThresholds().entrySet()) {
            List<Payment> candidates = payments.findInStatusSince(threshold.getKey(), now.minus(threshold.getValue()), STUCK_BATCH);
            for (Payment payment : candidates) {
                if (payment.evaluateStuck(threshold.getValue(), now)) {
                    payments.save(payment);
                    flaggedPerTenant.merge(payment.organizationId(), 1, Integer::sum);
                }
            }
        }
        flaggedPerTenant.forEach(signals::stuckPayments);
        return flaggedPerTenant.values().stream().mapToInt(Integer::intValue).sum();
    }

    // ------------------------------------------------------------------------

    /**
     * Walks the state machine from INITIATED to the outcome reported at ingestion
     * (e.g. a provider webhook that already says SETTLED or FAILED).
     */
    private void applyOutcome(Payment payment, PaymentStatus outcome, String failureCode, String failureMessage,
                              Integer latencyMs, String actor, Instant now) {
        List<PaymentStatus> path = switch (outcome) {
            case AUTHORIZED -> List.of(PaymentStatus.AUTHORIZED);
            case CAPTURED -> List.of(PaymentStatus.AUTHORIZED, PaymentStatus.CAPTURED);
            case PROCESSING -> List.of(PaymentStatus.AUTHORIZED, PaymentStatus.CAPTURED, PaymentStatus.PROCESSING);
            case SETTLED -> List.of(PaymentStatus.AUTHORIZED, PaymentStatus.CAPTURED, PaymentStatus.SETTLED);
            case FAILED -> List.of(PaymentStatus.FAILED);
            case CANCELLED -> List.of(PaymentStatus.CANCELLED);
            default -> throw new DomainException("INVALID_INITIAL_STATUS", "Cannot ingest a payment as " + outcome);
        };
        for (PaymentStatus step : path) {
            payment.transitionTo(step, "Reported by provider", step.isFailure() ? failureCode : null,
                    step.isFailure() ? failureMessage : null, latencyMs, actor, now);
        }
    }

    /**
     * Screens a new payment's counterparty when a name or country is known. Screening never
     * blocks ingestion: any internal failure leaves the payment NOT_SCREENED.
     */
    private CounterpartyScreeningPort.Outcome screen(Payment payment, String counterpartyName) {
        if ((counterpartyName == null || counterpartyName.isBlank()) && payment.country() == null) {
            return null;
        }
        CounterpartyScreeningPort.Outcome outcome;
        try {
            outcome = screening.screen(payment.organizationId(), payment.reference(), counterpartyName,
                    payment.country());
        } catch (RuntimeException e) {
            log.error("Screening of payment {} failed; ingesting it as NOT_SCREENED", payment.reference(), e);
            outcome = new CounterpartyScreeningPort.Outcome(PaymentScreeningStatus.NOT_SCREENED, 0, "");
        }
        payment.recordScreening(outcome.status());
        return outcome;
    }

    /** Fraud evaluation never blocks ingestion on an internal error: the payment is left unevaluated. */
    private FraudVerdict checkFraud(Actor actor, Payment payment, IngestCommand command, RiskAssessment risk,
                                    Instant now) {
        try {
            return fraudCheck.check(new FraudCheckPort.FraudInput(actor.organizationId(), payment.reference(),
                    payment.customerRef(), payment.money().amount(), payment.money().currency(), payment.country(),
                    command.cardBin(), command.customerEmail(), risk.score(), now, actor.userId(), actor.email()));
        } catch (RuntimeException e) {
            log.error("Fraud check of payment {} failed; ingesting it unevaluated", payment.reference(), e);
            return null;
        }
    }

    private static String abbreviate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 3) + "...";
    }

    private Payment load(long organizationId, String reference) {
        return payments.findByReference(organizationId, reference)
                .orElseThrow(() -> new NotFoundException("Payment", reference));
    }

    private PaymentView view(Payment payment) {
        return PaymentView.of(payment, providers.findById(payment.organizationId(), payment.providerId()).orElse(null));
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String reasonOr(String reason, String fallback) {
        return reason == null || reason.isBlank() ? fallback : reason;
    }

    private void audit(Actor actor, AuditAction action, Payment payment, RequestContext context, Map<String, String> details) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(), action, "PAYMENT",
                payment.reference(), AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(), details,
                clock.instant()));
    }

    /** Pushes the change to open consoles and records it for the tenant's webhook endpoints. */
    private void emit(long organizationId, String type, PaymentView view) {
        liveEvents.publish(organizationId, type, view);
        merchantEvents.publish(organizationId, type, view.reference(), merchantData(view));
    }

    /** The webhook payload: business fields only (no risk internals). */
    static java.util.Map<String, Object> merchantData(PaymentView v) {
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("reference", v.reference());
        data.put("merchantReference", v.merchantReference());
        data.put("amount", v.amount() == null ? null : v.amount().toPlainString());
        data.put("currency", v.currency());
        data.put("provider", v.providerCode());
        data.put("method", v.method() == null ? null : v.method().name());
        data.put("status", v.status() == null ? null : v.status().name());
        data.put("previousStatus", v.previousStatus() == null ? null : v.previousStatus().name());
        data.put("failureCode", v.failureCode());
        data.put("failureMessage", v.failureMessage());
        data.put("onHold", v.fraudHold());
        data.put("createdAt", v.createdAt() == null ? null : v.createdAt().toString());
        data.put("updatedAt", v.updatedAt() == null ? null : v.updatedAt().toString());
        return data;
    }
}
