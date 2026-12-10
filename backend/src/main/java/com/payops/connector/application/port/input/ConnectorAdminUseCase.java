package com.payops.connector.application.port.input;

import com.payops.connector.domain.ConnectorEnvironment;
import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.InboundEvent;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Administration of provider connections. Responses never contain secrets. */
public interface ConnectorAdminUseCase {

    List<ConnectionView> list(Actor actor);

    ConnectionView get(Actor actor, long id);

    ConnectionView create(Actor actor, CreateCommand command, RequestContext context);

    /** Null fields are left unchanged; a blank api key removes the stored one. */
    ConnectionView update(Actor actor, long id, UpdateCommand command, RequestContext context);

    ConnectionView deactivate(Actor actor, long id, RequestContext context);

    List<InboundEvent> events(Actor actor, long id, int limit);

    record CreateCommand(String providerCode, ConnectorType connectorType, ConnectorEnvironment environment,
                         String webhookSecret, String apiKey, Boolean settleOnCapture) {
    }

    record UpdateCommand(String webhookSecret, String apiKey, ConnectorEnvironment environment, Boolean active,
                         Boolean settleOnCapture) {
    }

    record ConnectionView(long id, long providerId, String providerCode, String providerName,
                          ConnectorType connectorType, ConnectorEnvironment environment, boolean active,
                          boolean settleOnCapture, boolean hasApiKey, String webhookUrl, Instant createdAt,
                          Instant updatedAt, Instant lastEventAt, Map<String, Long> eventsLast24h) {
    }
}
