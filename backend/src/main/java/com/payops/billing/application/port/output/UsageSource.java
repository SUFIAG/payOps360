package com.payops.billing.application.port.output;

import java.time.Instant;

/**
 * Reads usage from the modules that own it. Nothing is counted twice: payments, AI
 * interactions and accounts are the system of record.
 */
public interface UsageSource {

    long paymentsCreated(long organizationId, Instant from, Instant to);

    long aiTokens(long organizationId, Instant from, Instant to);

    long seatsInUse(long organizationId);
}
