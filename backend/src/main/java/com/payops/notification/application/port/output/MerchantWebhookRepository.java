package com.payops.notification.application.port.output;

import com.payops.notification.domain.WebhookDelivery;
import com.payops.notification.domain.WebhookEndpoint;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Endpoints, the event outbox and deliveries. Secrets are encrypted by the adapter. */
public interface MerchantWebhookRepository {

    WebhookEndpoint saveEndpoint(WebhookEndpoint endpoint);

    List<WebhookEndpoint> endpoints(long organizationId);

    Optional<WebhookEndpoint> endpoint(long organizationId, UUID publicId);

    Optional<WebhookEndpoint> endpointById(long id);

    void deleteEndpoint(long id);

    boolean anySubscriber(long organizationId, String eventType);

    /** Writes the event and one PENDING delivery per active subscribed endpoint; returns deliveries created. */
    int recordEvent(long organizationId, UUID eventId, String eventType, String subjectReference,
                    Map<String, Object> data, Instant now);

    List<WebhookDelivery> dueDeliveries(Instant now, int limit);

    List<WebhookDelivery> deliveries(long organizationId, long endpointId, int limit);

    Optional<WebhookDelivery> delivery(long organizationId, UUID publicId);

    void markDelivered(long deliveryId, int statusCode, Instant now);

    void markFailed(long deliveryId, Integer statusCode, String error, Instant nextAttemptAt, boolean dead);

    void requeue(long deliveryId, Instant now);
}
