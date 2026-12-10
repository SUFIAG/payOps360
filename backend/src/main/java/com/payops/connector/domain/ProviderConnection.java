package com.payops.connector.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * A tenant's connection to a provider account. Secrets are held encrypted; only the
 * application layer decrypts them, and only when it signs or verifies a request.
 */
public record ProviderConnection(Long id, long organizationId, long providerId, ConnectorType type, UUID endpointId,
                                 String webhookSecretEncrypted, String apiKeyEncrypted,
                                 ConnectorEnvironment environment, boolean settleOnCapture, boolean active,
                                 Instant createdAt, Instant updatedAt) {

    public boolean hasApiKey() {
        return apiKeyEncrypted != null && !apiKeyEncrypted.isBlank();
    }

    /** Public path a provider is configured to deliver webhooks to. */
    public String webhookPath() {
        return "/api/v1/webhooks/" + type.pathSegment() + "/" + endpointId;
    }
}
