package com.payops.notification.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.notification.application.port.input.WebhookEndpointUseCase;
import com.payops.notification.application.port.output.MerchantWebhookRepository;
import com.payops.notification.domain.MerchantEventType;
import com.payops.notification.domain.WebhookDelivery;
import com.payops.notification.domain.WebhookEndpoint;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class WebhookEndpointService implements WebhookEndpointUseCase {

    private static final int DELIVERY_PAGE = 50;

    private final MerchantWebhookRepository repository;
    private final MerchantWebhookService delivery;
    private final ChannelDeliverySettings settings;
    private final AuditTrail auditTrail;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public List<EndpointView> list(long organizationId) {
        return repository.endpoints(organizationId).stream().map(WebhookEndpointService::view).toList();
    }

    @Override
    public EndpointWithSecret create(Actor actor, EndpointCommand c, RequestContext context) {
        if (repository.endpoints(actor.organizationId()).size() >= WebhookEndpoint.MAX_PER_ORGANIZATION) {
            throw new DomainException("WEBHOOK_ENDPOINT_LIMIT", "An organisation can have at most "
                    + WebhookEndpoint.MAX_PER_ORGANIZATION + " webhook endpoints");
        }
        Instant now = clock.instant();
        String secret = WebhookEndpoint.newSecret();
        WebhookEndpoint saved = repository.saveEndpoint(new WebhookEndpoint(null, UUID.randomUUID(),
                actor.organizationId(), WebhookEndpoint.validateUrl(c.url(), settings.allowInsecureTargets()),
                description(c.description()), WebhookEndpoint.validateEventTypes(c.eventTypes()), secret,
                c.active() == null || c.active(), now, now));
        audit(actor, saved.publicId(), context, Map.of("change", "created", "url", saved.url()));
        return new EndpointWithSecret(view(saved), secret);
    }

    @Override
    public EndpointView update(Actor actor, UUID endpointId, EndpointCommand c, RequestContext context) {
        WebhookEndpoint e = load(actor.organizationId(), endpointId);
        WebhookEndpoint saved = repository.saveEndpoint(new WebhookEndpoint(e.id(), e.publicId(), e.organizationId(),
                WebhookEndpoint.validateUrl(c.url(), settings.allowInsecureTargets()), description(c.description()),
                WebhookEndpoint.validateEventTypes(c.eventTypes()), e.secret(),
                c.active() == null ? e.active() : c.active(), e.createdAt(), clock.instant()));
        audit(actor, saved.publicId(), context, Map.of("change", "updated", "url", saved.url(),
                "active", String.valueOf(saved.active())));
        return view(saved);
    }

    @Override
    public EndpointWithSecret rotateSecret(Actor actor, UUID endpointId, RequestContext context) {
        WebhookEndpoint e = load(actor.organizationId(), endpointId);
        String secret = WebhookEndpoint.newSecret();
        WebhookEndpoint saved = repository.saveEndpoint(new WebhookEndpoint(e.id(), e.publicId(), e.organizationId(),
                e.url(), e.description(), e.eventTypes(), secret, e.active(), e.createdAt(), clock.instant()));
        audit(actor, saved.publicId(), context, Map.of("change", "secret-rotated"));
        return new EndpointWithSecret(view(saved), secret);
    }

    @Override
    public void delete(Actor actor, UUID endpointId, RequestContext context) {
        WebhookEndpoint e = load(actor.organizationId(), endpointId);
        repository.deleteEndpoint(e.id());
        audit(actor, e.publicId(), context, Map.of("change", "deleted", "url", e.url()));
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public TestResult sendTest(Actor actor, UUID endpointId, RequestContext context) {
        WebhookEndpoint e = load(actor.organizationId(), endpointId);
        UUID eventId = UUID.randomUUID();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", eventId.toString());
        envelope.put("type", MerchantEventType.TEST_EVENT);
        envelope.put("created", clock.instant().toString());
        envelope.put("subject", "test");
        envelope.put("data", Map.of("message", "Test event sent by " + actor.email()));
        String body;
        try {
            body = objectMapper.writeValueAsString(envelope);
        } catch (JacksonException ex) {
            throw new IllegalStateException(ex);
        }
        TestResult result;
        try {
            int status = delivery.send(e, MerchantEventType.TEST_EVENT, eventId, UUID.randomUUID(), body);
            boolean ok = status >= 200 && status < 300;
            result = new TestResult(ok, status, ok ? "Delivered" : "The endpoint answered HTTP " + status);
        } catch (RuntimeException ex) {
            result = new TestResult(false, null, MerchantWebhookService.truncate(ex.getMessage()));
        }
        audit(actor, e.publicId(), context, Map.of("change", "test", "success", String.valueOf(result.success())));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DeliveryView> deliveries(long organizationId, UUID endpointId) {
        WebhookEndpoint e = load(organizationId, endpointId);
        return repository.deliveries(organizationId, e.id(), DELIVERY_PAGE).stream()
                .map(WebhookEndpointService::view).toList();
    }

    @Override
    public DeliveryView retry(Actor actor, UUID deliveryId, RequestContext context) {
        WebhookDelivery d = repository.delivery(actor.organizationId(), deliveryId)
                .orElseThrow(() -> new NotFoundException("Webhook delivery", deliveryId));
        if ("DELIVERED".equals(d.status())) {
            throw new DomainException("WEBHOOK_ALREADY_DELIVERED", "This delivery already succeeded");
        }
        Instant now = clock.instant();
        repository.requeue(d.id(), now);
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.WEBHOOK_DELIVERY_RETRIED, "WEBHOOK_DELIVERY", deliveryId.toString(), AuditOutcome.SUCCESS,
                context.ipAddress(), context.userAgent(), Map.of("eventType", d.eventType()), now));
        return repository.delivery(actor.organizationId(), deliveryId).map(WebhookEndpointService::view)
                .orElseThrow();
    }

    @Override
    public List<String> eventTypes() {
        return MerchantEventType.wireNames();
    }

    private WebhookEndpoint load(long organizationId, UUID endpointId) {
        return repository.endpoint(organizationId, endpointId)
                .orElseThrow(() -> new NotFoundException("Webhook endpoint", endpointId));
    }

    private static String description(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > 200) {
            throw new DomainException("WEBHOOK_ENDPOINT_INVALID", "Description is at most 200 characters");
        }
        return trimmed;
    }

    private static EndpointView view(WebhookEndpoint e) {
        return new EndpointView(e.publicId(), e.url(), e.description(), e.eventTypes(), e.active(), e.createdAt(),
                e.updatedAt());
    }

    private static DeliveryView view(WebhookDelivery d) {
        return new DeliveryView(d.publicId(), d.eventId(), d.eventType(), d.subjectReference(), d.status(),
                d.attempts(), d.lastStatusCode(), d.lastError(), d.createdAt(), d.nextAttemptAt(), d.deliveredAt());
    }

    private void audit(Actor actor, UUID endpointId, RequestContext context, Map<String, String> details) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.WEBHOOK_ENDPOINT_CHANGED, "WEBHOOK_ENDPOINT", endpointId.toString(), AuditOutcome.SUCCESS,
                context.ipAddress(), context.userAgent(), details, clock.instant()));
    }
}
