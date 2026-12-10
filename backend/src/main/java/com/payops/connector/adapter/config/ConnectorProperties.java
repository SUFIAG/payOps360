package com.payops.connector.adapter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Provider API endpoints (overridable for tests and proxies) and webhook limits.
 */
@ConfigurationProperties(prefix = "payops.connectors")
public record ConnectorProperties(String stripeApiBase, String checkoutSandboxApiBase, String checkoutLiveApiBase,
                                  Duration timeout, Integer maxWebhookBytes, String tapApiBase) {

    public ConnectorProperties {
        stripeApiBase = blank(stripeApiBase) ? "https://api.stripe.com" : stripeApiBase;
        checkoutSandboxApiBase = blank(checkoutSandboxApiBase) ? "https://api.sandbox.checkout.com" : checkoutSandboxApiBase;
        checkoutLiveApiBase = blank(checkoutLiveApiBase) ? "https://api.checkout.com" : checkoutLiveApiBase;
        timeout = timeout == null ? Duration.ofSeconds(10) : timeout;
        maxWebhookBytes = maxWebhookBytes == null ? 256 * 1024 : maxWebhookBytes;
        tapApiBase = blank(tapApiBase) ? "https://api.tap.company" : tapApiBase;
    }

    public static ConnectorProperties defaults() {
        return new ConnectorProperties(null, null, null, null, null, null);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
