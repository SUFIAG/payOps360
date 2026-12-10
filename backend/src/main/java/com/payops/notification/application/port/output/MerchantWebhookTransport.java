package com.payops.notification.application.port.output;

import java.util.Map;

/** POSTs a signed JSON body. Returns the HTTP status; throws on a network or SSRF-guard failure. */
public interface MerchantWebhookTransport {

    int post(String url, String body, Map<String, String> headers);
}
