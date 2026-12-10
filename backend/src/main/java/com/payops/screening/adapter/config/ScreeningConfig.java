package com.payops.screening.adapter.config;

import com.payops.screening.application.service.ScreeningSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.HashSet;

@Configuration
class ScreeningConfig {

    @Bean
    ScreeningSettings screeningSettings(ScreeningProperties properties) {
        return new ScreeningSettings(properties.matchThreshold(), new HashSet<>(properties.highRiskCountries()));
    }
}
