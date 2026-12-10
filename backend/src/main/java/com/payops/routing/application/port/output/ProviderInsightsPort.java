package com.payops.routing.application.port.output;

import com.payops.routing.domain.ProviderHealth;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** What routing needs to know about providers: catalogue, health, fees and recent outcomes. */
public interface ProviderInsightsPort {

    List<ProviderInfo> providers(long organizationId);

    /** Expected fee of a payment with this provider (fee schedule, else catalogue cost); empty when unknown. */
    Optional<BigDecimal> expectedFee(long organizationId, String providerCode, String method, String currency,
                                     BigDecimal amount);

    /**
     * Recent completed outcomes of a provider, newest first: payments that reached a final or
     * accepted state, plus failed routing attempts.
     */
    List<Outcome> recentOutcomes(long organizationId, String providerCode, Instant since, int limit);

    /** @param successRate recent success rate in percent; null when not known */
    record ProviderInfo(String code, String name, boolean active, ProviderHealth health, BigDecimal successRate) {
    }

    /** @param failureCode set when {@code failed} */
    record Outcome(Instant at, boolean failed, String failureCode) {
    }
}
