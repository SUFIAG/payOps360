package com.payops.shared.domain;

/**
 * The organisation reached a limit of its commercial plan (for example its seat count).
 * Mapped to HTTP 402 so clients can tell it apart from validation errors and rate limits.
 */
public class QuotaExceededException extends DomainException {

    private final String metric;
    private final long limit;

    public QuotaExceededException(String metric, long limit, String message) {
        super("PLAN_LIMIT_EXCEEDED", message);
        this.metric = metric;
        this.limit = limit;
    }

    public String metric() {
        return metric;
    }

    public long limit() {
        return limit;
    }
}
