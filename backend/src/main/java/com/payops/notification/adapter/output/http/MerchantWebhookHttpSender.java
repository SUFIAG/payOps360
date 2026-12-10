package com.payops.notification.adapter.output.http;

import com.payops.notification.application.port.output.MerchantWebhookTransport;
import com.payops.notification.application.service.ChannelDeliverySettings;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * Posts merchant webhooks with the same SSRF guard as the notification channels: https only, no
 * redirects, no proxy variables, and DNS answers vetted against {@link EgressAddressPolicy} inside the
 * client's resolver. Any HTTP status is returned (not thrown) so the caller can record it.
 */
@Component
class MerchantWebhookHttpSender implements MerchantWebhookTransport, DisposableBean {

    private final CloseableHttpClient httpClient;
    private final RestClient http;
    private final boolean allowInsecure;

    MerchantWebhookHttpSender(ChannelDeliverySettings settings,
                              @Value("${payops.notifications.connect-timeout:PT5S}") Duration connectTimeout,
                              @Value("${payops.notifications.read-timeout:PT10S}") Duration readTimeout) {
        this.allowInsecure = settings.allowInsecureTargets();
        this.httpClient = HttpChannelTransport.httpClient(allowInsecure
                ? SystemDefaultDnsResolver.INSTANCE : new VettingDnsResolver(), connectTimeout, readTimeout);
        this.http = RestClient.builder().requestFactory(new HttpComponentsClientHttpRequestFactory(httpClient))
                .defaultHeader("User-Agent", "PayOps360-Webhooks/1.0")
                .build();
    }

    @Override
    public int post(String url, String body, Map<String, String> headers) {
        URI uri = URI.create(url);
        HttpChannelTransport.guard(uri, allowInsecure);
        return http.post().uri(uri)
                .contentType(MediaType.APPLICATION_JSON)
                .headers(h -> headers.forEach(h::set))
                .body(body)
                .exchange((request, response) -> response.getStatusCode().value());
    }

    @Override
    public void destroy() throws IOException {
        httpClient.close();
    }
}
