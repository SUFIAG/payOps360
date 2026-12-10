package com.payops.billing.domain;

public record Usage(long payments, long aiTokens, long seats) {

    public long of(UsageMetric metric) {
        return switch (metric) {
            case PAYMENTS -> payments;
            case AI_TOKENS -> aiTokens;
            case SEATS -> seats;
        };
    }
}
