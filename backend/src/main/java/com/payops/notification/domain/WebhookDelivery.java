package com.payops.notification.domain;

import java.time.Instant;
import java.util.UUID;

/** One attempt series of one event to one endpoint. Status: PENDING, DELIVERED or DEAD. */
public record WebhookDelivery(long id, UUID publicId, long organizationId, long endpointId, UUID endpointPublicId,
                              UUID eventId, String eventType, String subjectReference, String payload,
                              Instant eventCreatedAt, String status, int attempts, Instant nextAttemptAt,
                              Integer lastStatusCode, String lastError, Instant createdAt, Instant deliveredAt) {
}
