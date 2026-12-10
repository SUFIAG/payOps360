package com.payops.analytics.adapter.config;

import com.payops.analytics.adapter.output.fx.BuiltInFxRateSource;
import com.payops.analytics.adapter.output.fx.EcbFxRateSource;
import com.payops.analytics.application.port.output.FxRateSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.net.URI;
import java.time.Clock;

/**
 * Chooses the FX feed. Tests never reach the network: the test profile always gets the
 * offline built-in source, and its scheduled refresh is off (see FxRateJobs).
 */
@Configuration
class FxConfig {

    static boolean isTestProfile(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("test"));
    }

    @Bean
    FxRateSource fxRateSource(FxProperties properties, Environment environment, Clock clock) {
        if (isTestProfile(environment) || "BUILT_IN".equals(properties.provider())) {
            return new BuiltInFxRateSource(clock);
        }
        if (!"ECB".equals(properties.provider())) {
            throw new IllegalStateException("Unknown payops.fx.provider: " + properties.provider());
        }
        return new EcbFxRateSource(URI.create(properties.ecbUrl()), properties.timeout());
    }
}
