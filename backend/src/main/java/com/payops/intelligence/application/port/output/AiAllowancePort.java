package com.payops.intelligence.application.port.output;

import java.time.Instant;

/**
 * The commercial plan's monthly AI token allowance. When it is used up, AI features fall
 * back to the deterministic engine instead of failing.
 */
public interface AiAllowancePort {

    Instant periodStart(long organizationId);

    boolean allows(long organizationId, long tokensUsedInPeriod);
}
