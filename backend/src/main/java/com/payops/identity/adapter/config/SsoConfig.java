package com.payops.identity.adapter.config;

import com.payops.identity.application.service.SsoSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration
class SsoConfig {

    @Bean
    SsoSettings ssoSettings(SsoProperties properties, Environment environment) {
        boolean allowHttp = properties.allowHttpLocalhost() != null
                ? properties.allowHttpLocalhost()
                : environment.acceptsProfiles(Profiles.of("dev", "test"));
        return new SsoSettings(properties.publicBaseUrl(), allowHttp);
    }
}
