package com.payops.it;

import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end HTTP checks for the Phase 5 modules: payouts, smart routing, fraud rules, AML and the status page. */
class Phase5ModulesIT extends IntegrationTestBase {

    /** A second administrator in the same organisation, for four-eyes checks. */
    private String secondAdmin(Tenant tenant) {
        String email = "checker-" + UUID.randomUUID().toString().substring(0, 8) + "@it.payops.test";
        users.save(User.register(tenant.organizationId(), email, "IT Checker", passwordHasher.hash(PASSWORD), Role.ADMIN,
                false, clock.instant()));
        Response login = post("/api/v1/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        return (String) login.data().get("accessToken");
    }

    @Test
    void payoutBatchNeedsASecondPersonToApproveAndExportsPain001() {
        Tenant tenant = newTenant();
        Response iban = post("/api/v1/payouts/iban/validate", tenant.token(), "{\"iban\":\"SA03 8000 0000 6080 1016 7519\"}");
        assertThat(iban.status()).as(iban.body()).isEqualTo(200);
        assertThat(iban.data().get("valid")).isEqualTo(true);

        Response beneficiary = post("/api/v1/payouts/beneficiaries", tenant.token(),
                "{\"name\":\"Acme Office Supplies\",\"iban\":\"SA0380000000608010167519\",\"email\":\"ap@acme.test\"}");
        assertThat(beneficiary.status()).as(beneficiary.body()).isIn(200, 201);
        long beneficiaryId = ((Number) beneficiary.data().get("id")).longValue();

        Response batch = post("/api/v1/payouts/batches", tenant.token(), """
                {"name":"IT batch","submit":true,"items":[{"beneficiaryId":%d,"amount":"1500.00","currency":"SAR","reference":"INV-1"}]}"""
                .formatted(beneficiaryId));
        assertThat(batch.status()).as(batch.body()).isIn(200, 201);
        assertThat(batch.data().get("status")).isEqualTo("PENDING_APPROVAL");
        long id = ((Number) batch.data().get("id")).longValue();

        Response self = post("/api/v1/payouts/batches/" + id + "/approve", tenant.token(), "{}");
        assertThat(self.status()).as("maker cannot approve own batch").isGreaterThanOrEqualTo(400);

        Response approved = post("/api/v1/payouts/batches/" + id + "/approve", secondAdmin(tenant), "{}");
        assertThat(approved.status()).as(approved.body()).isEqualTo(200);
        assertThat(approved.data().get("status")).isIn("APPROVED", "PROCESSING", "COMPLETED");

        Response pain = get("/api/v1/payouts/batches/" + id + "/pain001", tenant.token());
        assertThat(pain.status()).as(pain.body()).isEqualTo(200);
        assertThat(pain.body()).contains("pain.001.001.09").contains("SA0380000000608010167519");

        assertThat(get("/api/v1/payouts/kpis", tenant.token()).status()).isEqualTo(200);
    }

    @Test
    void routingRulesCanBeCreatedAndSimulated() {
        Tenant tenant = newTenant();
        createProvider(tenant, "fast");
        createProvider(tenant, "cheap");
        Response rule = post("/api/v1/routing/rules", tenant.token(), """
                {"name":"SAR to fast","conditions":{"currencies":["SAR"]},"strategy":"PRIORITY",
                 "targets":[{"providerCode":"fast","weight":0},{"providerCode":"cheap","weight":0}]}""");
        assertThat(rule.status()).as(rule.body()).isIn(200, 201);

        Response rules = get("/api/v1/routing/rules", tenant.token());
        assertThat(rules.status()).isEqualTo(200);
        assertThat(rules.body()).contains("SAR to fast");

        Response sim = post("/api/v1/routing/simulate", tenant.token(), "{\"amount\":100,\"currency\":\"SAR\",\"method\":\"CARD\"}");
        assertThat(sim.status()).as(sim.body()).isEqualTo(200);
        assertThat(sim.data().get("chosenProvider")).isEqualTo("fast");
    }

    @Test
    void fraudRuleSetPublishesAndBlockListStopsPayments() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        Response current = get("/api/v1/fraud/rules", tenant.token());
        assertThat(current.status()).as(current.body()).isEqualTo(200);

        Response published = put("/api/v1/fraud/rules", tenant.token(), """
                {"reviewAt":40,"blockAt":80,"note":"IT","rules":[
                 {"name":"Large","type":"AMOUNT_ABOVE","weight":50,"enabled":true,"mode":"ACTIVE","threshold":5000}]}""");
        assertThat(published.status()).as(published.body()).isEqualTo(200);

        Response entry = post("/api/v1/fraud/lists", tenant.token(), "{\"listType\":\"BLOCK\",\"kind\":\"CUSTOMER\",\"value\":\"CUS-BAD\"}");
        assertThat(entry.status()).as(entry.body()).isIn(200, 201);

        Response payment = post("/api/v1/payments", tenant.token(), """
                {"amount":9000,"currency":"SAR","providerCode":"gw","customerRef":"CUS-BAD","method":"BANK_TRANSFER","country":"SA"}""");
        assertThat(payment.status()).as(payment.body()).isIn(200, 201);

        Response cases = get("/api/v1/fraud/cases?decision=BLOCK", tenant.token());
        assertThat(cases.status()).isEqualTo(200);
        assertThat(cases.body()).contains("CUS-BAD");
    }

    @Test
    void amlAndOperationsEndpointsAnswer() {
        Tenant tenant = newTenant();
        assertThat(get("/api/v1/aml/rules", tenant.token()).body()).contains("STRUCTURING");
        assertThat(get("/api/v1/aml/kpis", tenant.token()).status()).isEqualTo(200);
        assertThat(get("/api/v1/aml/cases", tenant.token()).status()).isEqualTo(200);
        assertThat(get("/api/v1/ops/capabilities", tenant.token()).status()).isEqualTo(200);

        Response status = get("/api/v1/public/status", null);
        assertThat(status.status()).isEqualTo(200);
        assertThat(status.data()).containsKeys("overall", "components");
    }
}
