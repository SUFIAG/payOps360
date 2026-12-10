package com.payops.payout.adapter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param maxBatchItems   most rows in one payout batch (JSON or CSV)
 * @param maxAttempts     sends per item before a transient provider error becomes a failure
 * @param retryBackoff    delay before the first retry; doubles per attempt
 * @param claimSize       items sent per processor run
 * @param processingLease a claimed item older than this is treated as abandoned and sent again
 * @param processInterval delay between processor runs
 */
@ConfigurationProperties(prefix = "payops.payouts")
public record PayoutProperties(
        @DefaultValue("1000") int maxBatchItems,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("PT30S") Duration retryBackoff,
        @DefaultValue("200") int claimSize,
        @DefaultValue("PT5M") Duration processingLease,
        @DefaultValue("PT10S") Duration processInterval) {
}
