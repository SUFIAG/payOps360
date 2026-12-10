package com.payops.routing.domain;

import com.payops.shared.domain.DomainException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Walks the eligible providers of a plan: a provider that failed with a retryable reason is
 * recorded as a FAILED attempt and the next candidate is tried, up to {@code maxAttempts}.
 *
 * @param retryableCodes failure codes meaning "the provider could not process it" (timeouts,
 *                       unavailability), as opposed to declines that another provider would repeat
 */
public record FailoverPolicy(int maxAttempts, Set<String> retryableCodes) {

    public FailoverPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        retryableCodes = retryableCodes == null ? Set.of()
                : retryableCodes.stream().map(c -> c.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
    }

    public boolean isRetryable(String failureCode) {
        return failureCode != null && retryableCodes.contains(failureCode.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * @param eligible      providers to try, best first
     * @param knownFailures failure codes already reported by the first providers, attempt by attempt
     *                      (null entries mean "accepted"); attempts past the list are assumed accepted
     * @return the attempts made; the last one is the provider the payment is routed to
     */
    public List<RoutingAttempt> run(List<String> eligible, List<String> knownFailures, Instant now) {
        if (eligible.isEmpty()) {
            throw new DomainException("NO_ROUTE", "No healthy provider is available for this payment");
        }
        List<RoutingAttempt> attempts = new ArrayList<>();
        for (int i = 0; i < eligible.size(); i++) {
            String provider = eligible.get(i);
            String failure = i < knownFailures.size() ? knownFailures.get(i) : null;
            boolean retryable = isRetryable(failure);
            boolean hasNext = i + 1 < eligible.size() && i + 1 < maxAttempts;
            if (retryable && hasNext) {
                attempts.add(new RoutingAttempt(i + 1, provider, AttemptOutcome.FAILED, failure,
                        "Retryable failure " + failure + "; failing over to " + eligible.get(i + 1), now));
                continue;
            }
            String reason;
            if (failure == null) {
                reason = i == 0 ? "Best eligible candidate" : "Failover after previous attempt failed";
            } else if (!retryable) {
                reason = "Provider reported " + failure + ", which is not retried on another provider";
            } else {
                reason = "Provider reported " + failure + "; no further attempts (limit " + maxAttempts
                        + " or no candidate left)";
            }
            attempts.add(new RoutingAttempt(i + 1, provider, AttemptOutcome.ROUTED, failure, reason, now));
            break;
        }
        return attempts;
    }
}
