package com.payops.routing.domain;

import java.time.Instant;

/** @param failureCode the failure the provider reported for this attempt, if any */
public record RoutingAttempt(int attemptNo, String providerCode, AttemptOutcome outcome, String failureCode,
                             String reason, Instant at) {
}
