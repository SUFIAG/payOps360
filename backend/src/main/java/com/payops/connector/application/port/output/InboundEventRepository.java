package com.payops.connector.application.port.output;

import com.payops.connector.domain.InboundEvent;
import com.payops.connector.domain.WebhookEventStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface InboundEventRepository {

    /** Inserts the event unless its id was already received on the connection. Returns false for a duplicate. */
    boolean claim(InboundEvent event);

    void complete(long connectionId, String externalEventId, WebhookEventStatus status, String detail);

    List<InboundEvent> recent(long organizationId, long connectionId, int limit);

    Map<WebhookEventStatus, Long> countsSince(long organizationId, long connectionId, Instant since);

    Optional<Instant> lastReceived(long organizationId, long connectionId);
}
