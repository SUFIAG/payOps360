package com.payops.connector.adapter.output.gateway;

import com.payops.connector.adapter.config.ConnectorProperties;
import com.payops.connector.application.port.output.ProviderGateway.GatewayException;
import com.payops.connector.application.port.output.ProviderGateway.RefundState;
import com.payops.connector.application.port.output.ProviderGateway.RefundSubmission;
import com.payops.connector.application.port.output.SecretVault;
import com.payops.connector.domain.ConnectorEnvironment;
import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.ProviderConnection;
import com.payops.payment.domain.Money;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpProviderGatewayTest {

    private static final String API_KEY = "sk_test_51NotARealKeyAbCdEf";

    /** Test double that "encrypts" by prefixing, so the gateway must decrypt before use. */
    private static final SecretVault VAULT = new SecretVault() {
        @Override
        public String encrypt(String plaintext) {
            return "enc:" + plaintext;
        }

        @Override
        public String decrypt(String ciphertext) {
            return ciphertext.substring(4);
        }
    };

    private HttpServer server;
    private final Map<String, String> captured = new ConcurrentHashMap<>();
    private volatile int status = 200;
    private volatile String responseBody = "{}";
    private HttpProviderGateway gateway;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            captured.put("method", exchange.getRequestMethod());
            captured.put("path", exchange.getRequestURI().getPath());
            captured.put("authorization", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            captured.put("idempotency", String.valueOf(exchange.getRequestHeaders().getFirst("Idempotency-Key")));
            captured.put("ckoIdempotency", String.valueOf(exchange.getRequestHeaders().getFirst("Cko-Idempotency-Key")));
            captured.put("contentType", String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")));
            captured.put("body", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        gateway = new HttpProviderGateway(new ConnectorProperties(base, base + "/sandbox", base + "/live",
                Duration.ofSeconds(2), null, base + "/tap"), VAULT, JsonMapper.builder().build());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static ProviderConnection connection(ConnectorType type, ConnectorEnvironment environment) {
        Instant now = Instant.parse("2026-12-07T10:00:00Z");
        return new ProviderConnection(1L, 7L, 3L, type, UUID.randomUUID(), "enc:whsec_x", "enc:" + API_KEY,
                environment, true, true, now, now);
    }

    @Test
    void stripeRefundIsAFormPostWithIdempotencyKeyAndMinorUnits() {
        responseBody = "{\"id\":\"re_3QaTB2J2eZvKYlo21rF1\",\"object\":\"refund\",\"status\":\"succeeded\"}";
        RefundSubmission result = gateway.refund(connection(ConnectorType.STRIPE, ConnectorEnvironment.SANDBOX),
                "pi_3QaT7mJ2eZvKYlo21h8xYz9W", Money.of("50.25", "SAR"), "payops-refund-17");

        assertThat(result).isEqualTo(new RefundSubmission("re_3QaTB2J2eZvKYlo21rF1", RefundState.SUCCEEDED));
        assertThat(captured.get("method")).isEqualTo("POST");
        assertThat(captured.get("path")).isEqualTo("/v1/refunds");
        assertThat(captured.get("authorization")).isEqualTo("Bearer " + API_KEY);
        assertThat(captured.get("idempotency")).isEqualTo("payops-refund-17");
        assertThat(captured.get("contentType")).isEqualTo("application/x-www-form-urlencoded");
        assertThat(captured.get("body")).isEqualTo("payment_intent=pi_3QaT7mJ2eZvKYlo21h8xYz9W&amount=5025");
    }

    @Test
    void stripePendingRefundIsReportedAsPending() {
        responseBody = "{\"id\":\"re_pending_1\",\"status\":\"pending\"}";
        RefundSubmission result = gateway.refund(connection(ConnectorType.STRIPE, ConnectorEnvironment.LIVE),
                "pi_1", Money.of("1.000", "KWD"), "k1");
        assertThat(result.status()).isEqualTo(RefundState.PENDING);
        assertThat(captured.get("body")).endsWith("amount=1000");
    }

    @Test
    void stripeErrorsAreSanitised() {
        status = 401;
        responseBody = "{\"error\":{\"code\":\"api_key_expired\",\"message\":\"Expired API Key provided: "
                + API_KEY + "\",\"type\":\"invalid_request_error\"}}";
        assertThatThrownBy(() -> gateway.refund(connection(ConnectorType.STRIPE, ConnectorEnvironment.SANDBOX),
                "pi_1", Money.of("5", "SAR"), "k2"))
                .isInstanceOf(GatewayException.class)
                .hasMessage("Stripe rejected the refund (HTTP 401, api_key_expired)")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(API_KEY));
    }

    @Test
    void checkoutRefundUsesTheEnvironmentBaseUrlAndJson() {
        status = 202;
        responseBody = "{\"action_id\":\"act_r6m3dl3e4zlehoz4yd35xm7u3m\",\"reference\":\"payops-refund-9\"}";
        RefundSubmission result = gateway.refund(connection(ConnectorType.CHECKOUT, ConnectorEnvironment.SANDBOX),
                "pay_mbabizu24mvu3mela5njyhpit4", Money.of("100", "AED"), "payops-refund-9");

        assertThat(result).isEqualTo(new RefundSubmission("act_r6m3dl3e4zlehoz4yd35xm7u3m", RefundState.PENDING));
        assertThat(captured.get("path")).isEqualTo("/sandbox/payments/pay_mbabizu24mvu3mela5njyhpit4/refunds");
        assertThat(captured.get("authorization")).isEqualTo("Bearer " + API_KEY);
        assertThat(captured.get("ckoIdempotency")).isEqualTo("payops-refund-9");
        assertThat(captured.get("body")).contains("\"amount\":10000").contains("\"reference\":\"payops-refund-9\"");

        gateway.refund(connection(ConnectorType.CHECKOUT, ConnectorEnvironment.LIVE), "pay_live", Money.of("1", "AED"),
                "k3");
        assertThat(captured.get("path")).isEqualTo("/live/payments/pay_live/refunds");
    }

    @Test
    void tapRefundPostsADecimalAmountForTheCharge() {
        responseBody = "{\"id\":\"re_TS0420261211abcd\",\"status\":\"PENDING\"}";
        RefundSubmission result = gateway.refund(connection(ConnectorType.TAP, ConnectorEnvironment.LIVE),
                "chg_TS0120261211xyz", Money.of("12.500", "KWD"), "payops-refund-11");

        assertThat(result).isEqualTo(new RefundSubmission("re_TS0420261211abcd", RefundState.PENDING));
        assertThat(captured.get("path")).isEqualTo("/tap/v2/refunds");
        assertThat(captured.get("authorization")).isEqualTo("Bearer " + API_KEY);
        assertThat(captured.get("body")).contains("\"charge_id\":\"chg_TS0120261211xyz\"")
                .contains("\"currency\":\"KWD\"").contains("\"merchant\":\"payops-refund-11\"");

        status = 400;
        responseBody = "{\"errors\":[{\"code\":\"1126\",\"description\":\"Refund amount exceeds\"}]}";
        assertThatThrownBy(() -> gateway.refund(connection(ConnectorType.TAP, ConnectorEnvironment.LIVE), "chg_x",
                Money.of("1", "SAR"), "k4")).isInstanceOf(GatewayException.class)
                .hasMessage("Tap rejected the refund (HTTP 400, 1126)");
    }

    @Test
    void checkoutErrorsCarryOnlyTheErrorCodes() {
        status = 422;
        responseBody = "{\"request_id\":\"0HL80RJLS76I7\",\"error_type\":\"request_invalid\","
                + "\"error_codes\":[\"refund_amount_exceeds_balance\"]}";
        assertThatThrownBy(() -> gateway.refund(connection(ConnectorType.CHECKOUT, ConnectorEnvironment.SANDBOX),
                "pay_1", Money.of("5", "AED"), "k4"))
                .isInstanceOf(GatewayException.class)
                .hasMessage("Checkout.com rejected the refund (HTTP 422, request_invalid refund_amount_exceeds_balance)");
    }

    @Test
    void unreachableProviderGivesAGenericMessage() {
        server.stop(0);
        assertThatThrownBy(() -> gateway.refund(connection(ConnectorType.STRIPE, ConnectorEnvironment.SANDBOX),
                "pi_1", Money.of("5", "SAR"), "k5"))
                .isInstanceOf(GatewayException.class)
                .hasMessageNotContaining(API_KEY);
    }
}
