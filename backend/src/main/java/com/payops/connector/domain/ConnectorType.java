package com.payops.connector.domain;

import java.util.Locale;
import java.util.Optional;

/** Payment service providers PayOps360 has a native connector for. */
public enum ConnectorType {
    STRIPE("stripe"),
    CHECKOUT("checkout"),
    /** Tap Payments (GCC). */
    TAP("tap");

    private final String pathSegment;

    ConnectorType(String pathSegment) {
        this.pathSegment = pathSegment;
    }

    /** Lower-case name used in webhook URLs and idempotency keys. */
    public String pathSegment() {
        return pathSegment;
    }

    public static Optional<ConnectorType> fromPath(String segment) {
        if (segment == null) {
            return Optional.empty();
        }
        String value = segment.toLowerCase(Locale.ROOT);
        for (ConnectorType type : values()) {
            if (type.pathSegment.equals(value)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
