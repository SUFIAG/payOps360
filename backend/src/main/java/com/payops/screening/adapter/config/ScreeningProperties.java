package com.payops.screening.adapter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * @param matchThreshold    minimum name similarity (0..1) for a potential match
 * @param highRiskCountries ISO-3166 alpha-2 codes whose payments always need review
 * @param refreshEnabled    run the daily list refresh (the cron is payops.screening.refresh-cron)
 * @param httpTimeout       connect and read timeout of list downloads
 * @param indexSync         how often each instance checks for a list applied by another instance
 * @param pepUrl            PEP list (OpenSanctions simple CSV layout); blank disables PEP screening
 * @param pepCountries      keep only PEP entries linked to these ISO codes; empty keeps all
 */
@ConfigurationProperties(prefix = "payops.screening")
public record ScreeningProperties(
        @DefaultValue("0.90") double matchThreshold,
        @DefaultValue({"IR", "KP", "SY", "CU"}) List<String> highRiskCountries,
        @DefaultValue("true") boolean refreshEnabled,
        @DefaultValue("https://www.treasury.gov/ofac/downloads/sdn.csv") String ofacSdnUrl,
        @DefaultValue("https://www.treasury.gov/ofac/downloads/alt.csv") String ofacAltUrl,
        @DefaultValue("https://scsanctions.un.org/resources/xml/en/consolidated.xml") String unUrl,
        @DefaultValue("60s") Duration httpTimeout,
        @DefaultValue("PT5M") Duration indexSync,
        @DefaultValue("") String pepUrl,
        @DefaultValue({}) List<String> pepCountries) {
}
