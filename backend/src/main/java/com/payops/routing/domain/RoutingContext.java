package com.payops.routing.domain;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * The attributes of a (real or hypothetical) payment that routing rules look at.
 *
 * @param routingKey stable key of the payment (idempotency key, merchant reference or customer) used to
 *                   place it in a WEIGHTED split, so a replay lands on the same provider
 */
public record RoutingContext(BigDecimal amount, String currency, String method, String country, String customerRef,
                             String routingKey) {

    public RoutingContext {
        currency = upper(currency);
        country = upper(country);
        method = upper(method);
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }
}
