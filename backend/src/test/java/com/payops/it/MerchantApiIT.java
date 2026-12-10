package com.payops.it;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Merchant API: API keys (scopes, path allow-list, revocation) and outbound webhook endpoints and outbox. */
class MerchantApiIT extends IntegrationTestBase {

    private static final String PAYMENT = """
            {"amount":%s,"currency":"SAR","providerCode":"gw","customerRef":"CUS-API","method":"BANK_TRANSFER","country":"SA"}""";

    @Autowired
    JdbcTemplate jdbc;

    @SuppressWarnings("unchecked")
    @Test
    void apiKeyActsWithinItsScopesOnMerchantPathsOnlyAndStopsWhenRevoked() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");

        Response refused = post("/api/v1/developer/api-keys", tenant.token(),
                "{\"name\":\"bad\",\"scopes\":[\"USER_MANAGE\"]}");
        assertThat(refused.status()).as(refused.body()).isEqualTo(422);
        Response approve = post("/api/v1/developer/api-keys", tenant.token(),
                "{\"name\":\"bad\",\"scopes\":[\"REFUND_APPROVE\"]}");
        assertThat(approve.status()).isEqualTo(422);

        Response created = post("/api/v1/developer/api-keys", tenant.token(),
                "{\"name\":\"ERP\",\"scopes\":[\"PAYMENT_READ\",\"PAYMENT_WRITE\"],\"expiresInDays\":30}");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String secret = (String) created.data().get("secret");
        Map<String, Object> key = (Map<String, Object>) created.data().get("key");
        assertThat(secret).startsWith("pok_");
        assertThat(key.get("prefix")).isEqualTo(secret.substring(0, 12));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM api_keys WHERE key_sha256 = ? OR key_prefix = ?",
                Long.class, secret, secret)).isZero();

        Response pay = post("/api/v1/payments", secret, PAYMENT.formatted("25"));
        assertThat(pay.status()).as(pay.body()).isEqualTo(201);
        assertThat(get("/api/v1/payments", secret).status()).isEqualTo(200);

        // Out of scope, and off the merchant-path allow-list even with a matching scope.
        assertThat(get("/api/v1/ledger/accounts", secret).status()).isEqualTo(403);
        assertThat(get("/api/v1/account/me", secret).status()).isEqualTo(403);
        assertThat(get("/api/v1/users", secret).status()).isEqualTo(403);
        assertThat(get("/api/v1/developer/api-keys", secret).status()).isEqualTo(403);

        // Audit names the key.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE organization_id = ? AND actor_email = ?",
                Long.class, tenant.organizationId(), "api-key:" + key.get("prefix")))
                .isPositive();

        Response list = get("/api/v1/developer/api-keys", tenant.token());
        assertThat((List<Map<String, Object>>) list.json().get("data")).hasSize(1)
                .allSatisfy(k -> assertThat(k.get("lastUsedAt")).isNotNull());

        Response revoke = deleteRequest("/api/v1/developer/api-keys/" + key.get("id"), tenant.token());
        assertThat(revoke.status()).isEqualTo(200);
        assertThat(get("/api/v1/payments", secret).status()).isEqualTo(401);
        assertThat(get("/api/v1/payments", "pok_not-a-real-key").status()).isEqualTo(401);
    }

    @SuppressWarnings("unchecked")
    @Test
    void webhookEndpointGetsEventsInTheOutboxAndRefusesUnsafeUrls() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");

        Response insecure = post("/api/v1/developer/webhooks", tenant.token(),
                "{\"url\":\"http://example.com/hook\",\"eventTypes\":[\"payment.created\"]}");
        assertThat(insecure.status()).isEqualTo(422);
        Response unknown = post("/api/v1/developer/webhooks", tenant.token(),
                "{\"url\":\"https://example.com/hook\",\"eventTypes\":[\"payment.exploded\"]}");
        assertThat(unknown.status()).isEqualTo(422);

        Response created = post("/api/v1/developer/webhooks", tenant.token(),
                "{\"url\":\"https://example.com/hook\",\"description\":\"ERP\","
                        + "\"eventTypes\":[\"payment.created\",\"payment.updated\"]}");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertThat((String) created.data().get("secret")).startsWith("whsec_");
        String endpointId = (String) ((Map<String, Object>) created.data().get("endpoint")).get("id");
        assertThat(jdbc.queryForObject("SELECT secret_encrypted FROM webhook_endpoints WHERE public_id = ?::uuid",
                String.class, endpointId)).doesNotContain("whsec_");

        Response pay = post("/api/v1/payments", tenant.token(), PAYMENT.formatted("40"));
        assertThat(pay.status()).isEqualTo(201);
        String reference = (String) pay.data().get("reference");

        Map<String, Object> event = jdbc.queryForMap("SELECT e.event_type, e.payload::text AS payload, d.status "
                + "FROM merchant_events e JOIN webhook_deliveries d ON d.event_id = e.id "
                + "WHERE e.organization_id = ? AND e.subject_reference = ?", tenant.organizationId(), reference);
        assertThat(event.get("event_type")).isEqualTo("payment.created");
        assertThat(event.get("status")).isEqualTo("PENDING");
        assertThat((String) event.get("payload")).contains(reference).doesNotContain("riskFactors");

        Response deliveries = get("/api/v1/developer/webhooks/" + endpointId + "/deliveries", tenant.token());
        assertThat(deliveries.status()).isEqualTo(200);
        assertThat((List<Map<String, Object>>) deliveries.json().get("data")).isNotEmpty();

        // Another tenant sees neither the endpoint nor its deliveries.
        Tenant other = newTenant();
        assertThat(get("/api/v1/developer/webhooks/" + endpointId + "/deliveries", other.token()).status())
                .isEqualTo(404);

        Response paused = put("/api/v1/developer/webhooks/" + endpointId, tenant.token(),
                "{\"url\":\"https://example.com/hook\",\"eventTypes\":[\"payment.created\"],\"active\":false}");
        assertThat(paused.status()).as(paused.body()).isEqualTo(200);
        String second = (String) post("/api/v1/payments", tenant.token(), PAYMENT.formatted("41")).data()
                .get("reference");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM merchant_events WHERE subject_reference = ?",
                Long.class, second)).isZero();

        Response rotated = post("/api/v1/developer/webhooks/" + endpointId + "/rotate-secret", tenant.token(), "{}");
        assertThat(rotated.status()).isEqualTo(200);
        assertThat(rotated.data().get("secret")).isNotEqualTo(created.data().get("secret"));
        assertThat(deleteRequest("/api/v1/developer/webhooks/" + endpointId, tenant.token()).status()).isEqualTo(200);
    }
}
