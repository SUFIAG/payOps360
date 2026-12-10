package com.payops.iso20022.application.port.input;

import java.util.List;
import java.util.Set;

/**
 * Validates ISO 20022 documents against the official XSD of their message version. Every
 * PayOps360 export (and any module that emits ISO 20022, such as payouts) validates its output
 * before returning it.
 */
public interface SchemaValidationUseCase {

    String PACS_002_001_10 = "pacs.002.001.10";
    String CAMT_053_001_08 = "camt.053.001.08";
    String PAIN_001_001_09 = "pain.001.001.09";

    /** Message versions with a bundled schema. */
    Set<String> SUPPORTED = Set.of(PACS_002_001_10, CAMT_053_001_08, PAIN_001_001_09);

    /**
     * @param messageType a message identifier from {@link #SUPPORTED}, e.g. {@code pacs.002.001.10}
     * @throws com.payops.shared.domain.DomainException ISO20022_UNKNOWN_MESSAGE_TYPE for any other type
     */
    ValidationResult validate(String messageType, String xml);

    /**
     * Validates and throws when the document does not conform.
     *
     * @throws com.payops.iso20022.domain.InvalidIsoMessageException ISO20022_INVALID
     */
    default void requireValid(String messageType, String xml) {
        ValidationResult result = validate(messageType, xml);
        if (!result.valid()) {
            throw new com.payops.iso20022.domain.InvalidIsoMessageException(messageType, result.errors());
        }
    }

    /** @param errors schema violations with line and column, at most {@value #MAX_ERRORS} */
    record ValidationResult(boolean valid, List<String> errors) {

        public static final int MAX_ERRORS = 20;

        public ValidationResult {
            errors = List.copyOf(errors);
        }
    }
}
