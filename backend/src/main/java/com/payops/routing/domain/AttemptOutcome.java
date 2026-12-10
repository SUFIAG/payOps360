package com.payops.routing.domain;

public enum AttemptOutcome {
    /** The payment was handed to this provider. */
    ROUTED,
    /** The provider failed with a retryable reason; the next candidate was tried. */
    FAILED
}
