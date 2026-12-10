package com.payops.it;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentIngestIT extends IntegrationTestBase {

    private static final String BODY = """
            {"amount":%s,"currency":"SAR","providerCode":"gw","customerRef":"CUS-IT","method":"BANK_TRANSFER","country":"SA"}""";

    @Test
    void idempotencyKeyReplaysSameRequestAndRejectsADifferentOne() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        Map<String, String> key = Map.of("Idempotency-Key", "it-" + UUID.randomUUID());

        Response first = post("/api/v1/payments", tenant.token(), BODY.formatted("100.5"), key);
        Response replay = post("/api/v1/payments", tenant.token(), BODY.formatted("100.50"), key);
        Response reused = post("/api/v1/payments", tenant.token(), BODY.formatted("101"), key);

        assertThat(first.status()).isEqualTo(201);
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.header("Idempotent-Replayed")).isEqualTo("true");
        assertThat(replay.data().get("reference")).isEqualTo(first.data().get("reference"));
        assertThat(reused.status()).isEqualTo(422);
        assertThat(reused.errorCode()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void concurrentRequestsWithOneKeyCreateOnePaymentAndNeverFail() throws Exception {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        Map<String, String> key = Map.of("Idempotency-Key", "race-" + UUID.randomUUID());

        List<Callable<Response>> calls = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            calls.add(() -> post("/api/v1/payments", tenant.token(), BODY.formatted("42"), key));
        }
        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Response> responses = new ArrayList<>();
        try {
            for (Future<Response> f : pool.invokeAll(calls)) {
                responses.add(f.get());
            }
        } finally {
            pool.shutdown();
        }

        assertThat(responses).extracting(Response::status).allMatch(s -> s == 200 || s == 201 || s == 409);
        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 409)
                .allMatch(r -> "IDEMPOTENCY_IN_PROGRESS".equals(r.errorCode()));
        String reference = (String) responses.stream().filter(r -> r.status() == 201).findFirst().orElseThrow()
                .data().get("reference");
        assertThat(responses).filteredOn(r -> r.status() == 200)
                .allMatch(r -> reference.equals(r.data().get("reference")));
    }

    @Test
    void tenantsCannotSeeEachOthersPayments() {
        Tenant a = newTenant();
        Tenant b = newTenant();
        createProvider(a, "gw");
        Response created = post("/api/v1/payments", a.token(), BODY.formatted("10"));
        String reference = (String) created.data().get("reference");

        assertThat(get("/api/v1/payments/" + reference, a.token()).status()).isEqualTo(200);
        assertThat(get("/api/v1/payments/" + reference, b.token()).status()).isEqualTo(404);
    }
}
