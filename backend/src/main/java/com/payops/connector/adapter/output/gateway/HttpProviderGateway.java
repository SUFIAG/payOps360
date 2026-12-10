package com.payops.connector.adapter.output.gateway;

import com.payops.connector.adapter.config.ConnectorProperties;
import com.payops.connector.application.port.output.ProviderGateway;
import com.payops.connector.application.port.output.SecretVault;
import com.payops.connector.domain.ConnectorEnvironment;
import com.payops.connector.domain.MinorUnits;
import com.payops.connector.domain.ProviderConnection;
import com.payops.payment.domain.Money;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Refunds through the Stripe and Checkout.com REST APIs. Error messages carry the HTTP status
 * and the provider's error code only: never the API key, request body or raw response.
 */
@Slf4j
@Component
class HttpProviderGateway implements ProviderGateway {

    private final ConnectorProperties properties;
    private final SecretVault vault;
    private final ObjectMapper json;
    private final HttpClient http;

    HttpProviderGateway(ConnectorProperties properties, SecretVault vault, ObjectMapper json) {
        this.properties = properties;
        this.vault = vault;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(properties.timeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public RefundSubmission refund(ProviderConnection connection, String externalPaymentId, Money amount,
                                   String idempotencyKey) {
        if (!connection.hasApiKey()) {
            throw new GatewayException("The connection has no API key");
        }
        String apiKey = vault.decrypt(connection.apiKeyEncrypted());
        long minor = MinorUnits.toMinor(amount.amount(), amount.currency());
        return switch (connection.type()) {
            case STRIPE -> stripe(apiKey, externalPaymentId, minor, idempotencyKey);
            case CHECKOUT -> checkout(connection.environment(), apiKey, externalPaymentId, minor, idempotencyKey);
            case TAP -> tap(apiKey, externalPaymentId, amount, idempotencyKey);
        };
    }

    private RefundSubmission stripe(String apiKey, String paymentIntent, long minor, String idempotencyKey) {
        String form = "payment_intent=" + URLEncoder.encode(paymentIntent, StandardCharsets.UTF_8)
                + "&amount=" + minor;
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.stripeApiBase() + "/v1/refunds"))
                .timeout(properties.timeout())
                .header("Authorization", "Bearer " + apiKey)
                .header("Idempotency-Key", idempotencyKey)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response = send(request, "Stripe");
        JsonNode body = readOrNull(response.body());
        if (response.statusCode() / 100 != 2) {
            JsonNode error = body == null ? null : body.get("error");
            String code = error == null ? null : text(error, "code");
            throw new GatewayException("Stripe rejected the refund (HTTP " + response.statusCode()
                    + (code == null ? "" : ", " + code) + ")");
        }
        String id = body == null ? null : text(body, "id");
        String status = body == null ? null : text(body, "status");
        if (id == null) {
            throw new GatewayException("Stripe returned no refund id");
        }
        if ("failed".equals(status) || "canceled".equals(status)) {
            throw new GatewayException("Stripe reported the refund as " + status);
        }
        return new RefundSubmission(id, "succeeded".equals(status) ? RefundState.SUCCEEDED : RefundState.PENDING);
    }

    private RefundSubmission checkout(ConnectorEnvironment environment, String apiKey, String paymentId, long minor,
                                      String idempotencyKey) {
        String base = environment == ConnectorEnvironment.LIVE ? properties.checkoutLiveApiBase()
                : properties.checkoutSandboxApiBase();
        ObjectNode payload = json.createObjectNode();
        payload.put("amount", minor);
        payload.put("reference", idempotencyKey);
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/payments/"
                        + URLEncoder.encode(paymentId, StandardCharsets.UTF_8) + "/refunds"))
                .timeout(properties.timeout())
                .header("Authorization", "Bearer " + apiKey)
                .header("Cko-Idempotency-Key", idempotencyKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                .build();
        HttpResponse<String> response = send(request, "Checkout.com");
        JsonNode body = readOrNull(response.body());
        if (response.statusCode() / 100 != 2) {
            List<String> codes = new ArrayList<>();
            if (body != null) {
                String errorType = text(body, "error_type");
                if (errorType != null) {
                    codes.add(errorType);
                }
                JsonNode errorCodes = body.get("error_codes");
                if (errorCodes != null && errorCodes.isArray()) {
                    for (JsonNode code : errorCodes) {
                        if (code.isString() && codes.size() < 4) {
                            codes.add(code.asString());
                        }
                    }
                }
            }
            throw new GatewayException("Checkout.com rejected the refund (HTTP " + response.statusCode()
                    + (codes.isEmpty() ? "" : ", " + String.join(" ", codes)) + ")");
        }
        String actionId = body == null ? null : text(body, "action_id");
        if (actionId == null) {
            throw new GatewayException("Checkout.com returned no refund action id");
        }
        // Checkout.com refunds are asynchronous: the payment_refunded webhook confirms them.
        return new RefundSubmission(actionId, RefundState.PENDING);
    }

    /**
     * Tap refunds: POST /v2/refunds with the charge id and a decimal amount. The same key serves
     * sandbox and live (sk_test_ / sk_live_). Tap reports PENDING or REFUNDED; the refund webhook
     * confirms a pending one.
     */
    private RefundSubmission tap(String apiKey, String chargeId, Money amount, String idempotencyKey) {
        ObjectNode payload = json.createObjectNode();
        payload.put("charge_id", chargeId);
        payload.put("amount", amount.amount());
        payload.put("currency", amount.currency());
        payload.put("reason", "requested_by_customer");
        payload.putObject("reference").put("merchant", idempotencyKey);
        payload.putObject("metadata").put("idempotency_key", idempotencyKey);
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.tapApiBase() + "/v2/refunds"))
                .timeout(properties.timeout())
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                .build();
        HttpResponse<String> response = send(request, "Tap");
        JsonNode body = readOrNull(response.body());
        if (response.statusCode() / 100 != 2) {
            String code = null;
            JsonNode errors = body == null ? null : body.get("errors");
            if (errors != null && errors.isArray() && !errors.isEmpty()) {
                code = text(errors.get(0), "code");
            }
            throw new GatewayException("Tap rejected the refund (HTTP " + response.statusCode()
                    + (code == null ? "" : ", " + code) + ")");
        }
        String id = body == null ? null : text(body, "id");
        String status = body == null ? null : text(body, "status");
        if (id == null) {
            throw new GatewayException("Tap returned no refund id");
        }
        if ("FAILED".equals(status) || "DECLINED".equals(status) || "CANCELLED".equals(status)) {
            throw new GatewayException("Tap reported the refund as " + status);
        }
        return new RefundSubmission(id, "REFUNDED".equals(status) || "SUCCEEDED".equals(status)
                ? RefundState.SUCCEEDED : RefundState.PENDING);
    }

    private HttpResponse<String> send(HttpRequest request, String provider) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException e) {
            throw new GatewayException(provider + " did not answer in time");
        } catch (IOException e) {
            log.warn("{} refund call failed: {}", provider, e.getClass().getSimpleName());
            throw new GatewayException(provider + " could not be reached");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatewayException(provider + " call was interrupted");
        }
    }

    private JsonNode readOrNull(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return json.readTree(body);
        } catch (JacksonException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || !value.isString() ? null : value.stringValue();
    }
}
