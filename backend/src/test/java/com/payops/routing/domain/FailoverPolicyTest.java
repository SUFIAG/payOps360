package com.payops.routing.domain;

import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FailoverPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
    private final FailoverPolicy policy = new FailoverPolicy(3, Set.of("processor_timeout", "ISSUER_UNAVAILABLE"));

    @Test
    void routesToTheFirstCandidateWhenNothingFailed() {
        List<RoutingAttempt> attempts = policy.run(List.of("a", "b"), List.of(), NOW);
        assertThat(attempts).hasSize(1);
        assertThat(attempts.get(0).providerCode()).isEqualTo("a");
        assertThat(attempts.get(0).outcome()).isEqualTo(AttemptOutcome.ROUTED);
    }

    @Test
    void retryableFailureFailsOverToTheNextCandidate() {
        List<RoutingAttempt> attempts = policy.run(List.of("a", "b", "c"), List.of("PROCESSOR_TIMEOUT"), NOW);
        assertThat(attempts).extracting(RoutingAttempt::providerCode).containsExactly("a", "b");
        assertThat(attempts).extracting(RoutingAttempt::outcome).containsExactly(AttemptOutcome.FAILED, AttemptOutcome.ROUTED);
        assertThat(attempts.get(0).failureCode()).isEqualTo("PROCESSOR_TIMEOUT");
    }

    @Test
    void nonRetryableDeclineIsNotRetried() {
        List<RoutingAttempt> attempts = policy.run(List.of("a", "b"), List.of("INSUFFICIENT_FUNDS"), NOW);
        assertThat(attempts).hasSize(1);
        assertThat(attempts.get(0).providerCode()).isEqualTo("a");
        assertThat(attempts.get(0).reason()).contains("not retried");
    }

    @Test
    void maxAttemptsCapsTheChain() {
        List<RoutingAttempt> attempts = policy.run(List.of("a", "b", "c", "d"),
                List.of("PROCESSOR_TIMEOUT", "ISSUER_UNAVAILABLE", "PROCESSOR_TIMEOUT"), NOW);
        assertThat(attempts).extracting(RoutingAttempt::providerCode).containsExactly("a", "b", "c");
        assertThat(attempts.get(2).outcome()).isEqualTo(AttemptOutcome.ROUTED);
        assertThat(attempts.get(2).reason()).contains("no further attempts");
    }

    @Test
    void lastCandidateKeepsThePaymentEvenAfterARetryableFailure() {
        List<RoutingAttempt> attempts = policy.run(List.of("a"), Arrays.asList("PROCESSOR_TIMEOUT"), NOW);
        assertThat(attempts).hasSize(1);
        assertThat(attempts.get(0).outcome()).isEqualTo(AttemptOutcome.ROUTED);
    }

    @Test
    void noCandidateMeansNoRoute() {
        assertThatThrownBy(() -> policy.run(List.of(), List.of(), NOW))
                .isInstanceOf(DomainException.class).hasMessageContaining("No healthy provider");
    }
}
