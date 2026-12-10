package com.payops.identity.adapter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param publicBaseUrl           origin of the web console; the OIDC redirect URI registered at the
 *                                identity provider is {@code publicBaseUrl + "/sso/callback"}, the SAML
 *                                ACS is {@code publicBaseUrl + "/api/v1/auth/sso/saml/acs"}
 * @param allowHttpLocalhost      accept plain-http identity providers on loopback hosts; when unset it
 *                                is true only in the dev and test profiles
 * @param startMinResponseTime    minimum response time of the public SSO start endpoint, so known and
 *                                unknown e-mail domains cannot be told apart by timing (default 300 ms)
 */
@ConfigurationProperties(prefix = "payops.sso")
public record SsoProperties(String publicBaseUrl, Boolean allowHttpLocalhost, Duration startMinResponseTime) {

    public SsoProperties {
        publicBaseUrl = publicBaseUrl == null || publicBaseUrl.isBlank() ? "http://localhost:3000" : publicBaseUrl.trim();
        startMinResponseTime = startMinResponseTime == null || startMinResponseTime.isNegative()
                ? Duration.ofMillis(300) : startMinResponseTime;
    }
}
