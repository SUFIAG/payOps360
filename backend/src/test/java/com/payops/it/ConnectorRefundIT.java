package com.payops.it;

import com.payops.connector.domain.WebhookSignature;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End to end: a signed Stripe webhook creates a settled payment, a refund is requested by one
 * user and approved by another, and the full refund moves the payment to REFUNDED.
 */
class ConnectorRefundIT extends IntegrationTestBase {

    private static final String SECRET = "whsec_it_" + UUID.randomUUID().toString().replace("-", "");

    @Test
    void webhookCreatesPaymentAndApprovedFullRefundMarksItRefunded() {
        Tenant tenant = newTenant();
        createProvider(tenant, "stripe-sa");

        Response connection = post("/api/v1/connectors", tenant.token(), """
                {"providerCode":"stripe-sa","connectorType":"STRIPE","environment":"SANDBOX",
                 "webhookSecret":"%s"}""".formatted(SECRET));
        assertThat(connection.status()).isEqualTo(201);
        assertThat(connection.body()).doesNotContain(SECRET);
        assertThat(connection.data().get("hasApiKey")).isEqualTo(false);
        String webhookUrl = (String) connection.data().get("webhookUrl");
        assertThat(webhookUrl).startsWith("/api/v1/webhooks/stripe/");

        String paymentIntent = "pi_it_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        String event = """
                {"id":"evt_it_%s","object":"event","type":"payment_intent.succeeded","created":%d,
                 "data":{"object":{"id":"%s","object":"payment_intent","amount":15075,"amount_received":15075,
                 "currency":"sar","metadata":{"order_id":"ORD-IT-1"},"status":"succeeded"}}}"""
                .formatted(UUID.randomUUID(), clock.instant().getEpochSecond(), paymentIntent);

        // Bad signature: 401, nothing created.
        Response forged = post(webhookUrl, null, event, Map.of("Stripe-Signature",
                "t=" + clock.instant().getEpochSecond() + ",v1=" + "0".repeat(64)));
        assertThat(forged.status()).isEqualTo(401);
        assertThat(forged.errorCode()).isEqualTo("UNAUTHORIZED");

        Response accepted = post(webhookUrl, null, event, Map.of("Stripe-Signature", sign(event)));
        assertThat(accepted.status()).isEqualTo(200);
        assertThat(accepted.data().get("status")).isEqualTo("PROCESSED");

        Response duplicate = post(webhookUrl, null, event, Map.of("Stripe-Signature", sign(event)));
        assertThat(duplicate.status()).isEqualTo(200);
        assertThat(duplicate.data().get("status")).isEqualTo("DUPLICATE");

        Response payments = get("/api/v1/payments", tenant.token());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) payments.data().get("items");
        assertThat(items).hasSize(1);
        String reference = (String) items.get(0).get("reference");
        assertThat(items.get(0).get("status")).isEqualTo("SETTLED");
        assertThat(items.get(0).get("merchantReference")).isEqualTo("ORD-IT-1");

        Response refund = post("/api/v1/payments/" + reference + "/refunds", tenant.token(),
                "{\"amount\":150.75,\"reason\":\"Customer returned the goods\"}");
        assertThat(refund.status()).isEqualTo(201);
        Number refundId = (Number) refund.data().get("id");

        Response selfApproval = post("/api/v1/refunds/" + refundId + "/approve", tenant.token(), "{}");
        assertThat(selfApproval.status()).isEqualTo(403);
        assertThat(selfApproval.errorCode()).isEqualTo("FOUR_EYES_REQUIRED");

        String checker = secondAdmin(tenant);
        Response approved = post("/api/v1/refunds/" + refundId + "/approve", checker, "{}");
        assertThat(approved.status()).isEqualTo(200);
        assertThat(approved.data().get("status")).isEqualTo("SUCCEEDED");

        Response payment = get("/api/v1/payments/" + reference, tenant.token());
        assertThat(payment.body()).contains("\"status\":\"REFUNDED\"");

        Response events = get("/api/v1/connectors/" + connection.data().get("id") + "/events", tenant.token());
        assertThat(events.status()).isEqualTo(200);
        assertThat(events.body()).contains("PROCESSED").doesNotContain("ORD-IT-1");
    }

    private String sign(String body) {
        long t = clock.instant().getEpochSecond();
        byte[] signed = (t + "." + body).getBytes(StandardCharsets.UTF_8);
        return "t=" + t + ",v1=" + WebhookSignature.hmacHex(SECRET, signed);
    }

    private String secondAdmin(Tenant tenant) {
        String email = "checker-" + UUID.randomUUID().toString().substring(0, 8) + "@it.payops.test";
        users.save(User.register(tenant.organizationId(), email, "IT Checker", passwordHasher.hash(PASSWORD),
                Role.ADMIN, false, clock.instant()));
        Response login = post("/api/v1/auth/login", null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(login.status()).isEqualTo(200);
        return (String) login.data().get("accessToken");
    }
}
