package com.payops.analytics.adapter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Indicative FX rate feed. The refresh schedule itself is {@code payops.fx.refresh-cron}
 * (default 16:30 Europe/Berlin, Monday to Friday).
 *
 * @param refreshEnabled run the scheduled daily refresh (default true; never in the test profile)
 * @param provider       {@code ECB} (default) or {@code BUILT_IN}, an offline source returning
 *                       the built-in table; the test profile always uses {@code BUILT_IN}
 * @param ecbUrl         ECB daily reference rates document
 * @param timeout        connect and read timeout of the feed request (default 10s)
 */
@ConfigurationProperties(prefix = "payops.fx")
public record FxProperties(Boolean refreshEnabled, String provider, String ecbUrl, Duration timeout) {

    public static final String DEFAULT_ECB_URL = "https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml";

    public FxProperties {
        refreshEnabled = refreshEnabled == null ? Boolean.TRUE : refreshEnabled;
        provider = provider == null || provider.isBlank() ? "ECB" : provider.trim().toUpperCase(java.util.Locale.ROOT);
        ecbUrl = ecbUrl == null || ecbUrl.isBlank() ? DEFAULT_ECB_URL : ecbUrl;
        timeout = timeout == null ? Duration.ofSeconds(10) : timeout;
    }
}
