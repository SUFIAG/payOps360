package com.payops.notification.application.service;

import com.payops.notification.application.port.input.WebhookDeliveryUseCase;
import com.payops.notification.application.port.output.MerchantWebhookRepository;
import com.payops.notification.application.port.output.MerchantWebhookTransport;
import com.payops.notification.domain.WebhookDelivery;
import com.payops.notification.domain.WebhookEndpoint;
import com.payops.shared.application.MerchantEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Outbound merchant webhooks: records events in the outbox (inside the caller's transaction) and
 * delivers them with retries.
 *
 * <p>Wire format: JSON envelope {@code {id, type, created, subject, data}}, signed with HMAC-SHA256
 * over {@code "<unix seconds>.<body>"}. Headers: {@code X-PayOps-Signature: t=<ts>,v1=<hex>},
 * {@code X-PayOps-Event}, {@code X-PayOps-Event-Id} (stable across retries, for de-duplication) and
 * {@code X-PayOps-Delivery}. Any 2xx is success; anything else is retried with backoff
 * ({@link WebhookEndpoint#backoffAfter(int)}) until {@link WebhookEndpoint#MAX_ATTEMPTS} attempts.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MerchantWebhookService implements MerchantEventPublisher, WebhookDeliveryUseCase {

    static final String SIGNATURE_HEADER = "X-PayOps-Signature";

    private final MerchantWebhookRepository repository;
    private final MerchantWebhookTransport transport;
    private final ChannelDeliverySettings settings;
    private final Clock clock;

    @Override
    @Transactional
    public void publish(long organizationId, String eventType, String subjectReference, Map<String, Object> data) {
        if (!repository.anySubscriber(organizationId, eventType)) {
            return;
        }
        Instant now = clock.instant();
        UUID eventId = UUID.randomUUID();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", eventId.toString());
        envelope.put("type", eventType);
        envelope.put("created", now.toString());
        envelope.put("subject", subjectReference);
        envelope.put("data", data == null ? Map.of() : data);
        repository.recordEvent(organizationId, eventId, eventType, subjectReference, envelope, now);
    }

    @Override
    public int deliverDue() {
        List<WebhookDelivery> due = repository.dueDeliveries(clock.instant(), settings.batchSize());
        for (WebhookDelivery delivery : due) {
            deliver(delivery);
        }
        return due.size();
    }

    private void deliver(WebhookDelivery d) {
        WebhookEndpoint endpoint = repository.endpointById(d.endpointId()).orElse(null);
        if (endpoint == null || !endpoint.active()) {
            return;
        }
        Instant now = clock.instant();
        Integer status = null;
        String error;
        try {
            status = send(endpoint, d.eventType(), d.eventId(), d.publicId(), d.payload());
            if (status >= 200 && status < 300) {
                repository.markDelivered(d.id(), status, now);
                return;
            }
            error = "HTTP " + status;
        } catch (RuntimeException e) {
            error = truncate(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        int attempts = d.attempts() + 1;
        boolean dead = attempts >= WebhookEndpoint.MAX_ATTEMPTS;
        repository.markFailed(d.id(), status, error, now.plus(WebhookEndpoint.backoffAfter(attempts)), dead);
        log.warn("Webhook delivery failed delivery={} endpoint={} event={} attempt={}/{}{}", d.publicId(),
                endpoint.publicId(), d.eventType(), attempts, WebhookEndpoint.MAX_ATTEMPTS, dead ? " (dead)" : "");
    }

    /** Signs and posts one body; returns the HTTP status. */
    int send(WebhookEndpoint endpoint, String eventType, UUID eventId, UUID deliveryId, String body) {
        long timestamp = clock.instant().getEpochSecond();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(SIGNATURE_HEADER, "t=" + timestamp + ",v1=" + sign(endpoint.secret(), timestamp + "." + body));
        headers.put("X-PayOps-Event", eventType);
        headers.put("X-PayOps-Event-Id", eventId.toString());
        headers.put("X-PayOps-Delivery", deliveryId.toString());
        return transport.post(endpoint.url(), body, headers);
    }

    public static String sign(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    static String truncate(String value) {
        return value == null ? null : value.length() <= 500 ? value : value.substring(0, 500);
    }
}
