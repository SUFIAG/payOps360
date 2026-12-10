package com.payops.connector.domain;

import java.time.Instant;

/** Log line of one received webhook (no payload, only its hash). */
public record InboundEvent(Long id, long organizationId, long connectionId, String externalEventId,
                           String eventType, String payloadSha256, WebhookEventStatus status, String detail,
                           Instant receivedAt) {
}
