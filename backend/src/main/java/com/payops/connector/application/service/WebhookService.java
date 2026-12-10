package com.payops.connector.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.connector.application.port.input.WebhookIntakeUseCase;
import com.payops.connector.application.port.output.CaseSink;
import com.payops.connector.application.port.output.ConnectionRepository;
import com.payops.connector.application.port.output.InboundEventRepository;
import com.payops.connector.application.port.output.PaymentLedger;
import com.payops.connector.application.port.output.PaymentLinkRepository;
import com.payops.connector.application.port.output.ProviderLookup;
import com.payops.connector.application.port.output.SecretVault;
import com.payops.connector.application.port.output.WebhookEventParser;
import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.InboundEvent;
import com.payops.connector.domain.MinorUnits;
import com.payops.connector.domain.NormalizedEvent;
import com.payops.connector.domain.ProviderConnection;
import com.payops.connector.domain.ProviderPaymentState;
import com.payops.connector.domain.TransitionPath;
import com.payops.connector.domain.WebhookEventStatus;
import com.payops.connector.domain.WebhookSignature;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Verifies and applies provider webhooks. Each event is claimed (unique per connection and
 * event id) and applied in one transaction, so a redelivery is either DUPLICATE or, after a
 * crash, processed again from scratch. Business failures are recorded as FAILED and answered
 * with 200 (a retry would fail the same way); unexpected errors roll back without a record so
 * the provider's retry can succeed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebhookService implements WebhookIntakeUseCase {

    private final ConnectionRepository connections;
    private final InboundEventRepository events;
    private final PaymentLinkRepository links;
    private final ProviderLookup providers;
    private final PaymentLedger ledger;
    private final CaseSink cases;
    private final WebhookEventParser parser;
    private final SecretVault vault;
    private final AuditTrail auditTrail;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public Optional<Long> organizationFor(ConnectorType type, UUID endpointId) {
        if (type == null || endpointId == null) {
            return Optional.empty();
        }
        return connections.findByEndpoint(endpointId).filter(c -> c.active() && c.type() == type)
                .map(ProviderConnection::organizationId);
    }

    @Override
    public Outcome receive(ConnectorType type, UUID endpointId, byte[] body, String signatureHeader,
                           RequestContext context) {
        Optional<ProviderConnection> found = type == null || endpointId == null ? Optional.empty()
                : connections.findByEndpoint(endpointId).filter(c -> c.active() && c.type() == type);
        if (found.isEmpty()) {
            reject(null, null, type, "unknown endpoint", context);
            return Outcome.rejected();
        }
        ProviderConnection connection = found.get();
        if (!WebhookSignature.verify(type, vault.decrypt(connection.webhookSecretEncrypted()), parser.signedPayload(type, body),
                signatureHeader, clock.instant())) {
            reject(connection.organizationId(), connection.id(), type, "invalid signature", context);
            return Outcome.rejected();
        }
        String hash = WebhookSignature.sha256Hex(body);
        NormalizedEvent event;
        try {
            event = parser.parse(type, body);
        } catch (RuntimeException e) {
            event = null;
        }
        if (event == null || event.externalEventId() == null || event.externalEventId().isBlank()) {
            String eventId = "unparsed:" + hash;
            record(connection, eventId, "unparsed", hash, WebhookEventStatus.FAILED,
                    "The payload is not a recognised " + type + " event");
            return new Outcome(true, WebhookEventStatus.FAILED, eventId);
        }
        NormalizedEvent parsed = event;
        try {
            Applied applied = transactions.execute(tx -> {
                if (!events.claim(inbound(connection, parsed, hash, WebhookEventStatus.PROCESSED, null))) {
                    return new Applied(WebhookEventStatus.DUPLICATE, null);
                }
                Applied result = apply(connection, parsed);
                events.complete(connection.id(), parsed.externalEventId(), result.status(), result.detail());
                return result;
            });
            return new Outcome(true, applied.status(), parsed.externalEventId());
        } catch (DomainException e) {
            record(connection, parsed.externalEventId(), parsed.eventType(), hash, WebhookEventStatus.FAILED,
                    truncate(e.getMessage()));
            return new Outcome(true, WebhookEventStatus.FAILED, parsed.externalEventId());
        }
    }

    /** Applies one verified, first-seen event. Runs inside the claiming transaction. */
    Applied apply(ProviderConnection connection, NormalizedEvent event) {
        long org = connection.organizationId();
        if (event.kind() == NormalizedEvent.Kind.UNSUPPORTED) {
            return new Applied(WebhookEventStatus.IGNORED, "Event type is not used by PayOps360");
        }
        if (event.externalPaymentId() == null || event.externalPaymentId().isBlank()) {
            return new Applied(WebhookEventStatus.IGNORED, "Event carries no payment id");
        }
        if (event.kind() == NormalizedEvent.Kind.PAYMENT_STATUS) {
            return applyPaymentStatus(connection, event);
        }
        Optional<String> reference = links.paymentReference(connection.id(), event.externalPaymentId());
        if (reference.isEmpty()) {
            return new Applied(WebhookEventStatus.IGNORED, "Payment " + event.externalPaymentId()
                    + " is not known to PayOps360");
        }
        switch (event.kind()) {
            case REFUND -> {
                if (event.refunds().isEmpty()) {
                    return new Applied(WebhookEventStatus.IGNORED, "Refund event without an amount");
                }
                for (NormalizedEvent.RefundInfo refund : event.refunds()) {
                    cases.refundReported(org, reference.get(), refund, event.currency());
                }
                return new Applied(WebhookEventStatus.PROCESSED, "Refund recorded on " + reference.get());
            }
            case DISPUTE_OPENED -> {
                cases.disputeOpened(org, reference.get(), event.dispute(), event.currency());
                return new Applied(WebhookEventStatus.PROCESSED, "Dispute opened on " + reference.get());
            }
            case DISPUTE_RESOLVED -> {
                cases.disputeResolved(org, reference.get(), event.dispute(), event.currency());
                return new Applied(WebhookEventStatus.PROCESSED, "Dispute resolved on " + reference.get());
            }
            default -> {
                return new Applied(WebhookEventStatus.IGNORED, "Event type is not used by PayOps360");
            }
        }
    }

    private Applied applyPaymentStatus(ProviderConnection connection, NormalizedEvent event) {
        long org = connection.organizationId();
        PaymentStatus target = target(event.paymentState(), connection.settleOnCapture());
        Optional<String> reference = links.paymentReference(connection.id(), event.externalPaymentId());
        if (reference.isEmpty()) {
            if (event.amountMinor() == null || event.currency() == null) {
                return new Applied(WebhookEventStatus.IGNORED, "First event for payment "
                        + event.externalPaymentId() + " carries no amount");
            }
            String providerCode = providers.byId(org, connection.providerId())
                    .map(ProviderLookup.ProviderRef::code)
                    .orElseThrow(() -> new DomainException("PROVIDER_MISSING", "The connection's provider no longer exists"));
            // Guest checkouts carry no provider customer; the external payment id keeps the record pseudonymous.
            String customerRef = event.customerRef() != null && !event.customerRef().isBlank()
                    ? event.customerRef()
                    : "guest:" + connection.type().pathSegment() + ":" + event.externalPaymentId();
            String created = ledger.create(org, new PaymentLedger.NewPayment(
                    connection.type().pathSegment() + ":" + event.externalPaymentId(), event.merchantReference(),
                    MinorUnits.toDecimal(event.amountMinor(), event.currency()), event.currency().toUpperCase(),
                    providerCode, customerRef, event.cardLast4(), event.country(), target,
                    target == PaymentStatus.FAILED ? event.failureCode() : null,
                    target == PaymentStatus.FAILED ? event.failureMessage() : null));
            links.save(org, connection.id(), event.externalPaymentId(), created);
            return new Applied(WebhookEventStatus.PROCESSED, "Payment " + created + " recorded as " + target);
        }
        PaymentStatus current = ledger.status(org, reference.get()).orElse(null);
        if (current == null) {
            return new Applied(WebhookEventStatus.IGNORED, "Payment " + reference.get() + " no longer exists");
        }
        if (current == target) {
            return new Applied(WebhookEventStatus.IGNORED, "Payment " + reference.get() + " is already " + target);
        }
        List<PaymentStatus> path = TransitionPath.shortest(current, target, PaymentStatus::allowedTransitions);
        if (path.isEmpty()) {
            return new Applied(WebhookEventStatus.IGNORED, "No legal transition from " + current + " to " + target
                    + " (stale or out-of-order event)");
        }
        for (PaymentStatus step : path) {
            boolean failed = step == PaymentStatus.FAILED;
            ledger.transition(org, reference.get(), step, "provider webhook " + event.eventType(),
                    failed ? event.failureCode() : null, failed ? event.failureMessage() : null);
        }
        return new Applied(WebhookEventStatus.PROCESSED, "Payment " + reference.get() + " moved " + current
                + " -> " + target);
    }

    static PaymentStatus target(ProviderPaymentState state, boolean settleOnCapture) {
        return switch (state) {
            case INITIATED -> PaymentStatus.INITIATED;
            case AUTHORIZED -> PaymentStatus.AUTHORIZED;
            case CAPTURED -> settleOnCapture ? PaymentStatus.SETTLED : PaymentStatus.CAPTURED;
            case FAILED -> PaymentStatus.FAILED;
            case CANCELLED -> PaymentStatus.CANCELLED;
        };
    }

    private void record(ProviderConnection connection, String eventId, String eventType, String hash,
                        WebhookEventStatus status, String detail) {
        transactions.executeWithoutResult(tx -> {
            if (!events.claim(new InboundEvent(null, connection.organizationId(), connection.id(), eventId,
                    truncate(eventType, 100), hash, status, detail, clock.instant()))) {
                log.debug("Webhook event {} on connection {} already recorded", eventId, connection.id());
            }
        });
    }

    private InboundEvent inbound(ProviderConnection connection, NormalizedEvent event, String hash,
                                 WebhookEventStatus status, String detail) {
        return new InboundEvent(null, connection.organizationId(), connection.id(),
                truncate(event.externalEventId(), 255), truncate(event.eventType() == null ? "unknown"
                : event.eventType(), 100), hash, status, detail, clock.instant());
    }

    private void reject(Long organizationId, Long connectionId, ConnectorType type, String reason,
                        RequestContext context) {
        Map<String, String> details = new HashMap<>();
        details.put("connector", type == null ? "unknown" : type.name());
        details.put("reason", reason);
        auditTrail.record(new AuditEntry(organizationId, null, null, AuditAction.PROVIDER_WEBHOOK_REJECTED,
                "PROVIDER_CONNECTION", connectionId == null ? null : String.valueOf(connectionId),
                AuditOutcome.DENIED, context.ipAddress(), context.userAgent(), details, clock.instant()));
    }

    private static String truncate(String value) {
        return truncate(value, 500);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    record Applied(WebhookEventStatus status, String detail) {
    }
}
