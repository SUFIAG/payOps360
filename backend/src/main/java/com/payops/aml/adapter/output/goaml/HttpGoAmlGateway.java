package com.payops.aml.adapter.output.goaml;

import com.payops.aml.application.port.output.GoAmlGateway;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Posts the goAML XML to the FIU's report-upload endpoint. The URL is platform configuration
 * ({@code payops.aml.goaml.submission-url}, https only), never tenant input, so a tenant cannot aim it
 * at an internal address. The tenant's credential goes in {@code Authorization: Bearer}. FIUs differ
 * in how they answer; the report id is taken from an {@code X-Report-Id} header or a
 * {@code <reportId>}/{@code "reportId"} value in the body when present.
 */
@Slf4j
@Component
class HttpGoAmlGateway implements GoAmlGateway {

    private static final Pattern REPORT_ID = Pattern.compile("(?:<reportId>|\"reportId\"\\s*:\\s*\"?)([A-Za-z0-9_-]{1,100})");

    private final URI endpoint;
    private final HttpClient http;

    HttpGoAmlGateway(@Value("${payops.aml.goaml.submission-url:}") String url,
                     @Value("${payops.aml.goaml.timeout:PT30S}") Duration timeout) {
        URI uri = url == null || url.isBlank() ? null : URI.create(url.trim());
        if (uri != null && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalStateException("payops.aml.goaml.submission-url must be https");
        }
        this.endpoint = uri;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public boolean configured() {
        return endpoint != null;
    }

    @Override
    public Result submit(String credential, byte[] reportXml, String entityReference) {
        if (endpoint == null) {
            throw new IllegalStateException("goAML submission is not configured");
        }
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/xml")
                .header("Authorization", "Bearer " + credential)
                .header("X-Entity-Reference", entityReference)
                .POST(HttpRequest.BodyPublishers.ofByteArray(reportXml))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            String body = response.body() == null ? "" : response.body();
            String reportId = response.headers().firstValue("X-Report-Id").orElseGet(() -> {
                Matcher m = REPORT_ID.matcher(body);
                return m.find() ? m.group(1) : null;
            });
            boolean ok = response.statusCode() >= 200 && response.statusCode() < 300;
            return new Result(ok, response.statusCode(), reportId, body.length() > 1000 ? body.substring(0, 1000) : body);
        } catch (IOException e) {
            return new Result(false, null, null, "Network error: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, null, null, "Interrupted");
        }
    }
}
