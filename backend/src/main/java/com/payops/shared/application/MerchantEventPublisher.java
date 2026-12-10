package com.payops.shared.application;

import java.util.Map;

/**
 * Output port for events a tenant's own systems receive through outbound webhooks
 * ({@code payment.updated}, {@code refund.updated} ...). Call it inside the transaction that makes
 * the business change: the event is written to an outbox in that transaction and delivered later,
 * so a rolled-back change never produces an event and a committed one is never lost.
 *
 * @param data JSON-friendly values only (strings, numbers, booleans, nested maps and lists)
 */
public interface MerchantEventPublisher {

    void publish(long organizationId, String eventType, String subjectReference, Map<String, Object> data);

    /** For modules and tests that do not deliver webhooks. */
    MerchantEventPublisher NONE = (organizationId, eventType, subjectReference, data) -> { };
}
