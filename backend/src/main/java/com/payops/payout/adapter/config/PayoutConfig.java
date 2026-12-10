package com.payops.payout.adapter.config;

import com.payops.payout.application.service.PayoutLimits;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PayoutConfig {

    @Bean
    com.payops.payout.application.service.BankRailSettings bankRailSettings(BankRailProperties bank) {
        return new com.payops.payout.application.service.BankRailSettings(java.util.Set.copyOf(bank.successStatuses()));
    }

    @Bean
    PayoutLimits payoutLimits(PayoutProperties properties) {
        return new PayoutLimits(Math.max(properties.maxBatchItems(), 1), Math.max(properties.maxAttempts(), 1),
                properties.retryBackoff(), Math.max(properties.claimSize(), 1), properties.processingLease());
    }
}
