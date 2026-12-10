package com.payops.billing.domain;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;

/**
 * A calendar month in the organisation's time zone, so a Riyadh tenant's March starts at
 * 00:00 Riyadh time, not at midnight UTC.
 */
public record BillingPeriod(YearMonth month, ZoneId zone) {

    public static BillingPeriod containing(Instant instant, ZoneId zone) {
        return new BillingPeriod(YearMonth.from(instant.atZone(zone)), zone);
    }

    public Instant start() {
        return month.atDay(1).atStartOfDay(zone).toInstant();
    }

    /** Exclusive end. */
    public Instant end() {
        return month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
    }

    public BillingPeriod previous() {
        return new BillingPeriod(month.minusMonths(1), zone);
    }
}
