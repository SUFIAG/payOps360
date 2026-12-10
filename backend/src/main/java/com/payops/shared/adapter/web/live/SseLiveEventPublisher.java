package com.payops.shared.adapter.web.live;

import com.payops.shared.application.LiveEventPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Serialises a live event once and hands it to the {@link LiveFanout}, which reaches the
 * streams on this instance (single node) or on every instance (Redis pub/sub).
 */
@Component
@RequiredArgsConstructor
class SseLiveEventPublisher implements LiveEventPublisher {

    private final ObjectMapper objectMapper;
    private final LiveFanout fanout;

    @Override
    public void publish(long organizationId, String type, Object payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot serialise live event " + type, e);
        }
        fanout.broadcast(organizationId, type, json);
    }
}
