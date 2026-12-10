package com.payops.connector.application.port.output;

import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.NormalizedEvent;

/** Turns a provider's webhook JSON into a {@link NormalizedEvent}. */
public interface WebhookEventParser {

    /** @throws IllegalArgumentException when the body is not a webhook event of that provider */
    NormalizedEvent parse(ConnectorType type, byte[] body);

    /**
     * The bytes the provider signed: the raw body for most providers; Tap signs a canonical string of
     * selected fields. Empty when the body cannot be read.
     */
    default byte[] signedPayload(ConnectorType type, byte[] body) {
        return body;
    }
}
