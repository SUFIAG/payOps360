package com.payops.iso20022.domain;

import com.payops.shared.domain.DomainException;

import java.util.List;

/**
 * A generated ISO 20022 document does not conform to its schema. This is a server defect, never
 * a client error: the web layer answers 500 with code {@code ISO20022_INVALID}.
 */
public class InvalidIsoMessageException extends DomainException {

    public static final String CODE = "ISO20022_INVALID";

    private final String messageType;
    private final List<String> errors;

    public InvalidIsoMessageException(String messageType, List<String> errors) {
        super(CODE, "The generated " + messageType + " document failed ISO 20022 schema validation.");
        this.messageType = messageType;
        this.errors = List.copyOf(errors);
    }

    public String messageType() {
        return messageType;
    }

    public List<String> errors() {
        return errors;
    }
}
