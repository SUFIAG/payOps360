package com.payops.connector.adapter.output.parser;

import com.payops.connector.application.port.output.WebhookEventParser;
import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.NormalizedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
class JacksonWebhookEventParser implements WebhookEventParser {

    private final ObjectMapper json;

    @Override
    public NormalizedEvent parse(ConnectorType type, byte[] body) {
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Malformed JSON");
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Event must be a JSON object");
        }
        return switch (type) {
            case STRIPE -> StripeEventMapper.map(root);
            case CHECKOUT -> CheckoutEventMapper.map(root);
            case TAP -> TapEventMapper.map(root);
        };
    }

    @Override
    public byte[] signedPayload(ConnectorType type, byte[] body) {
        if (type != ConnectorType.TAP) {
            return body;
        }
        try {
            JsonNode root = json.readTree(body);
            return root == null || !root.isObject() ? new byte[0] : TapEventMapper.canonical(root);
        } catch (JacksonException e) {
            return new byte[0];
        }
    }
}
