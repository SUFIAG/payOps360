package com.payops.routing.domain;

public enum CircuitState {
    /** Normal operation. */
    CLOSED,
    /** Too many consecutive retryable failures recently: the provider is skipped. */
    OPEN,
    /** Cool-down elapsed after tripping: traffic is allowed again on trial, after closed candidates. */
    HALF_OPEN
}
