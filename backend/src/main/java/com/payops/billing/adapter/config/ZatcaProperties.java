package com.payops.billing.adapter.config;

import com.payops.billing.domain.ZatcaEnvironment;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * ZATCA phase 2 ({@code payops.zatca.*}). Seller address parts complete the national address the
 * UBL document needs (building number and district are mandatory for the seller).
 */
@ConfigurationProperties(prefix = "payops.zatca")
public record ZatcaProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("https://gw-fatoora.zatca.gov.sa/e-invoicing/developer-portal") String sandboxUrl,
        @DefaultValue("https://gw-fatoora.zatca.gov.sa/e-invoicing/simulation") String simulationUrl,
        @DefaultValue("https://gw-fatoora.zatca.gov.sa/e-invoicing/core") String productionUrl,
        @DefaultValue("PT20S") Duration timeout,
        @DefaultValue("PT1M") Duration interval,
        String sellerStreet,
        String sellerBuildingNumber,
        String sellerDistrict,
        @DefaultValue("Head office") String branchName,
        @DefaultValue("Software services") String industry) {

    public String baseUrl(ZatcaEnvironment environment) {
        return switch (environment) {
            case SANDBOX -> sandboxUrl;
            case SIMULATION -> simulationUrl;
            case PRODUCTION -> productionUrl;
        };
    }
}
