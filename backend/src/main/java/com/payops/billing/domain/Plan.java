package com.payops.billing.domain;

/**
 * A commercial plan. Amounts are minor units of {@code currency} (halalas for SAR), VAT
 * exclusive. A null limit means unlimited.
 */
public record Plan(String code, int displayOrder, long monthlyPriceMinor, String currency, Long includedPayments,
                   long overagePer1000Minor, Integer seatLimit, Long aiTokenLimit) {

    /** The limit of a metric, or null when the plan has none. */
    public Long limitOf(UsageMetric metric) {
        return switch (metric) {
            case PAYMENTS -> includedPayments;
            case SEATS -> seatLimit == null ? null : seatLimit.longValue();
            case AI_TOKENS -> aiTokenLimit;
        };
    }

    /** Payments are never refused: usage above the included volume is billed as overage. */
    public boolean enforces(UsageMetric metric) {
        return metric != UsageMetric.PAYMENTS && limitOf(metric) != null;
    }
}
