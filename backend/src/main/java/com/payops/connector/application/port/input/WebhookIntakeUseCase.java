package com.payops.connector.application.port.input;

import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.WebhookEventStatus;
import com.payops.shared.application.RequestContext;

import java.util.Optional;
import java.util.UUID;

/**
 * Receives signed provider webhooks. The web adapter first resolves the tenant of the endpoint
 * (across tenants), then switches the request to that tenant's data scope and calls
 * {@link #receive}.
 */
public interface WebhookIntakeUseCase {

    /** Organisation owning the active connection behind a public endpoint id. */
    Optional<Long> organizationFor(ConnectorType type, UUID endpointId);

    /**
     * Verifies, deduplicates and applies one webhook. A {@code null} type or endpoint means the
     * URL did not name a known connector; the call is rejected and audited.
     */
    Outcome receive(ConnectorType type, UUID endpointId, byte[] body, String signatureHeader, RequestContext context);

    /** {@code accepted=false} means signature or endpoint invalid (HTTP 401). */
    record Outcome(boolean accepted, WebhookEventStatus status, String eventId) {

        public static Outcome rejected() {
            return new Outcome(false, null, null);
        }
    }
}
