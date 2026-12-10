package com.payops.notification.application.port.input;

import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Tenant administration of outbound webhook endpoints and their delivery log. */
public interface WebhookEndpointUseCase {

    List<EndpointView> list(long organizationId);

    /** The secret is returned here and on rotation only. */
    EndpointWithSecret create(Actor actor, EndpointCommand command, RequestContext context);

    EndpointView update(Actor actor, UUID endpointId, EndpointCommand command, RequestContext context);

    EndpointWithSecret rotateSecret(Actor actor, UUID endpointId, RequestContext context);

    void delete(Actor actor, UUID endpointId, RequestContext context);

    TestResult sendTest(Actor actor, UUID endpointId, RequestContext context);

    List<DeliveryView> deliveries(long organizationId, UUID endpointId);

    DeliveryView retry(Actor actor, UUID deliveryId, RequestContext context);

    List<String> eventTypes();

    record EndpointCommand(String url, String description, List<String> eventTypes, Boolean active) {
    }

    record EndpointView(UUID id, String url, String description, List<String> eventTypes, boolean active,
                        Instant createdAt, Instant updatedAt) {
    }

    record EndpointWithSecret(EndpointView endpoint, String secret) {
    }

    record TestResult(boolean success, Integer statusCode, String detail) {
    }

    record DeliveryView(UUID id, UUID eventId, String eventType, String subjectReference, String status, int attempts,
                        Integer lastStatusCode, String lastError, Instant createdAt, Instant nextAttemptAt,
                        Instant deliveredAt) {
    }
}
