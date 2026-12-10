package com.payops.routing.adapter.output.provider;

import com.payops.provider.application.port.input.ProviderCatalogUseCase;
import com.payops.provider.application.port.input.ProviderView;
import com.payops.reconciliation.application.port.input.FeeScheduleUseCase;
import com.payops.reconciliation.application.port.input.FeeScheduleUseCase.FeeScheduleView;
import com.payops.reconciliation.domain.FeeSchedule;
import com.payops.routing.application.port.output.ProviderInsightsPort;
import com.payops.routing.domain.ProviderHealth;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Bridges routing to the provider catalogue and health (provider module), the fee schedules
 * (reconciliation module) and recent payment outcomes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ProviderInsightsAdapter implements ProviderInsightsPort {

    private final ProviderCatalogUseCase catalog;
    private final FeeScheduleUseCase feeSchedules;
    private final JdbcTemplate jdbc;

    @Override
    public List<ProviderInfo> providers(long organizationId) {
        return catalog.list(organizationId).stream().map(ProviderInsightsAdapter::toInfo).toList();
    }

    @Override
    public Optional<BigDecimal> expectedFee(long organizationId, String providerCode, String method, String currency,
                                            BigDecimal amount) {
        try {
            FeeScheduleView view = feeSchedules.feeSchedule(organizationId, providerCode);
            FeeSchedule schedule = new FeeSchedule(view.rules().stream()
                    .map(r -> new FeeSchedule.Rule(r.method(), r.currency(), r.percentage(), r.fixedFee()))
                    .toList(), view.fallbackPercentage());
            return schedule.expectedFee(method, currency, amount);
        } catch (RuntimeException e) {
            log.warn("No fee estimate for provider {}: {}", providerCode, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public List<Outcome> recentOutcomes(long organizationId, String providerCode, Instant since, int limit) {
        Timestamp from = Timestamp.from(since);
        return jdbc.query("""
                SELECT at, failed, failure_code FROM (
                    SELECT p.status_changed_at AS at, p.status IN ('FAILED', 'RETRY_FAILED') AS failed, p.failure_code
                    FROM payments p JOIN providers pr ON pr.id = p.provider_id
                    WHERE p.organization_id = ? AND pr.organization_id = ? AND lower(pr.code) = lower(?)
                      AND p.created_at >= ? AND p.status_changed_at >= ?
                      AND p.status NOT IN ('INITIATED', 'CANCELLED', 'RETRY_PENDING', 'RETRY_IN_PROGRESS')
                    UNION ALL
                    SELECT a.created_at AS at, TRUE AS failed, a.failure_code
                    FROM routing_attempts a
                    WHERE a.organization_id = ? AND lower(a.provider_code) = lower(?) AND a.outcome = 'FAILED'
                      AND a.created_at >= ?
                ) o ORDER BY at DESC LIMIT ?
                """, (rs, n) -> new Outcome(rs.getTimestamp("at").toInstant(), rs.getBoolean("failed"),
                        rs.getString("failure_code")),
                organizationId, organizationId, providerCode, from, from, organizationId, providerCode, from, limit);
    }

    private static ProviderInfo toInfo(ProviderView view) {
        ProviderView.Health health = view.health();
        ProviderHealth status = health == null || health.status() == null ? ProviderHealth.UNKNOWN
                : switch (health.status()) {
                    case HEALTHY -> ProviderHealth.HEALTHY;
                    case DEGRADED -> ProviderHealth.DEGRADED;
                    case CRITICAL -> ProviderHealth.DOWN;
                    case UNKNOWN -> ProviderHealth.UNKNOWN;
                };
        // An UNKNOWN verdict means too little traffic: its success rate is not meaningful.
        BigDecimal rate = status == ProviderHealth.UNKNOWN || health == null ? null : health.successRate();
        return new ProviderInfo(view.code(), view.name(), view.active(), status, rate);
    }
}
