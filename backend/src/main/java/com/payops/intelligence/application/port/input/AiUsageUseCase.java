package com.payops.intelligence.application.port.input;

import java.time.Instant;

/** Generative AI consumption, for usage metering. */
public interface AiUsageUseCase {

    /** Input plus output tokens of the organisation's AI calls in [from, to). */
    long tokensUsed(long organizationId, Instant from, Instant to);
}
