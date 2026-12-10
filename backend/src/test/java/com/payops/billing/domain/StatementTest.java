package com.payops.billing.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class StatementTest {

    private static final Plan STARTER = new Plan("STARTER", 1, 190_000, "SAR", 50_000L, 4_000, 5, 1_000_000L);
    private static final Plan ENTERPRISE = new Plan("ENTERPRISE", 3, 2_500_000, "SAR", null, 0, null, 50_000_000L);

    @Test
    void withinIncludedVolumeOnlyThePlanFeeAndVatAreCharged() {
        Statement s = Statement.compute(YearMonth.of(2026, 3), STARTER, new Usage(50_000, 10, 3));
        assertThat(s.lines()).extracting(Statement.Line::code).containsExactly("PLAN_FEE");
        assertThat(s.subtotalMinor()).isEqualTo(190_000);
        assertThat(s.vatMinor()).isEqualTo(28_500);
        assertThat(s.totalMinor()).isEqualTo(218_500);
    }

    @Test
    void overageIsBilledPerStartedThousandPayments() {
        Statement s = Statement.compute(YearMonth.of(2026, 3), STARTER, new Usage(51_001, 0, 1));
        assertThat(s.lines()).hasSize(2);
        Statement.Line overage = s.lines().get(1);
        assertThat(overage.quantity()).isEqualTo(2); // 1,001 extra payments = 2 started blocks
        assertThat(overage.amountMinor()).isEqualTo(8_000);
        assertThat(s.subtotalMinor()).isEqualTo(198_000);
        assertThat(s.vatMinor()).isEqualTo(29_700);
    }

    @Test
    void unlimitedPlansHaveNoOverageAndEnforceNoSeatLimit() {
        Statement s = Statement.compute(YearMonth.of(2026, 3), ENTERPRISE, new Usage(9_000_000, 0, 400));
        assertThat(s.lines()).hasSize(1);
        assertThat(ENTERPRISE.enforces(UsageMetric.SEATS)).isFalse();
        assertThat(ENTERPRISE.enforces(UsageMetric.AI_TOKENS)).isTrue();
        assertThat(STARTER.enforces(UsageMetric.PAYMENTS)).as("payments are a soft limit").isFalse();
    }

    @Test
    void billingMonthFollowsTheTenantTimeZone() {
        ZoneId riyadh = ZoneId.of("Asia/Riyadh");
        // 22:30 UTC on 31 March is already 01:30 on 1 April in Riyadh (UTC+3).
        BillingPeriod period = BillingPeriod.containing(Instant.parse("2026-03-31T22:30:00Z"), riyadh);
        assertThat(period.month()).isEqualTo(YearMonth.of(2026, 4));
        assertThat(period.start()).isEqualTo(Instant.parse("2026-03-31T21:00:00Z"));
        assertThat(period.previous().month()).isEqualTo(YearMonth.of(2026, 3));
    }
}
