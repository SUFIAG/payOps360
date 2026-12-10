package com.payops.schedule.adapter.config;

import com.payops.schedule.application.service.ScheduleSettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ScheduleConfig {

    @Bean
    ScheduleSettings scheduleSettings(@Value("${payops.schedules.max-consecutive-failures:3}") int maxFailures,
                                      @Value("${payops.schedules.batch-size:200}") int batchSize,
                                      @Value("${payops.schedules.max-catch-up:1000}") int maxCatchUp) {
        return new ScheduleSettings(maxFailures, batchSize, maxCatchUp);
    }
}
