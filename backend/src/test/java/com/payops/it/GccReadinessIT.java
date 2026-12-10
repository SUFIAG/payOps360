package com.payops.it;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3 (GCC readiness): regional settings, plans and limits, usage statements and
 * full server-side export, end to end over HTTP against PostgreSQL.
 */
class GccReadinessIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void newOrganisationsDefaultToRiyadhAndUsersCanChooseArabicAndHijri() {
        Tenant tenant = newTenant();
        Map<String, Object> prefs = get("/api/v1/account/preferences", tenant.token()).data();
        assertThat(prefs).containsEntry("timeZone", "Asia/Riyadh").containsEntry("effectiveLocale", "en")
                .containsEntry("calendar", "GREGORIAN");

        Response updated = put("/api/v1/account/preferences", tenant.token(), "{\"locale\":\"ar\",\"calendar\":\"HIJRI\"}");
        assertThat(updated.status()).as(updated.body()).isEqualTo(200);
        assertThat(updated.data()).containsEntry("locale", "ar").containsEntry("effectiveLocale", "ar")
                .containsEntry("calendar", "HIJRI");

        @SuppressWarnings("unchecked")
        Map<String, Object> me = (Map<String, Object>) get("/api/v1/account/me", tenant.token()).data().get("preferences");
        assertThat(me).containsEntry("effectiveLocale", "ar");

        assertThat(put("/api/v1/account/preferences", tenant.token(), "{\"locale\":\"fr\",\"calendar\":\"HIJRI\"}")
                .status()).isEqualTo(400);
    }

    @Test
    void administratorsSetOrganisationRegionAndBadValuesAreRefused() {
        Tenant tenant = newTenant();
        Response ok = put("/api/v1/organization/settings", tenant.token(),
                "{\"baseCurrency\":\"aed\",\"timeZone\":\"Asia/Dubai\",\"defaultLocale\":\"ar\"}");
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
        assertThat(ok.data()).containsEntry("baseCurrency", "AED").containsEntry("timeZone", "Asia/Dubai")
                .containsEntry("effectiveLocale", "ar");

        Response badZone = put("/api/v1/organization/settings", tenant.token(),
                "{\"baseCurrency\":\"SAR\",\"timeZone\":\"AST\",\"defaultLocale\":\"en\"}");
        assertThat(badZone.status()).isEqualTo(422);
        assertThat(badZone.errorCode()).isEqualTo("INVALID_TIME_ZONE");
        Response badCurrency = put("/api/v1/organization/settings", tenant.token(),
                "{\"baseCurrency\":\"XYZ\",\"timeZone\":\"Asia/Riyadh\",\"defaultLocale\":\"en\"}");
        assertThat(badCurrency.errorCode()).isEqualTo("INVALID_CURRENCY");
    }

    @Test
    void seatLimitOfThePlanIsEnforcedWith402AndAudited() {
        Tenant tenant = newTenant();
        // STARTER (the default plan for tenants without a subscription) allows 5 seats; the admin uses one.
        for (int i = 1; i <= 4; i++) {
            Response invited = invite(tenant, "user" + i);
            assertThat(invited.status()).as(invited.body()).isLessThan(300);
        }
        Response refused = invite(tenant, "user5");
        assertThat(refused.status()).as(refused.body()).isEqualTo(402);
        assertThat(refused.errorCode()).isEqualTo("PLAN_LIMIT_EXCEEDED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE organization_id = ? AND action = 'PLAN_LIMIT_REACHED'",
                Long.class, tenant.organizationId())).isEqualTo(1L);

        Response upgraded = put("/api/v1/billing/subscription", tenant.token(), "{\"planCode\":\"GROWTH\"}");
        assertThat(upgraded.status()).as(upgraded.body()).isEqualTo(200);
        assertThat(invite(tenant, "user5").status()).isLessThan(300);

        Response downgrade = put("/api/v1/billing/subscription", tenant.token(), "{\"planCode\":\"STARTER\"}");
        assertThat(downgrade.status()).isEqualTo(402);
    }

    @Test
    void overviewAndStatementShowUsageOverageAndVat() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        for (int i = 0; i < 3; i++) {
            assertThat(post("/api/v1/payments", tenant.token(), payment(100 + i, "SETTLED")).status()).isEqualTo(201);
        }
        Response overview = get("/api/v1/billing/overview", tenant.token());
        assertThat(overview.status()).as(overview.body()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> usage = (Map<String, Object>) overview.data().get("usage");
        assertThat(((Number) usage.get("payments")).longValue()).isEqualTo(3);
        assertThat(((Number) usage.get("seats")).longValue()).isEqualTo(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> estimate = (Map<String, Object>) overview.data().get("estimate");
        // STARTER: SAR 1,900.00 + 15 % VAT.
        assertThat(((Number) estimate.get("subtotalMinor")).longValue()).isEqualTo(190_000);
        assertThat(((Number) estimate.get("vatMinor")).longValue()).isEqualTo(28_500);
        assertThat(((Number) estimate.get("totalMinor")).longValue()).isEqualTo(218_500);

        String month = YearMonth.now(ZoneId.of("Asia/Riyadh")).toString();
        Response csv = get("/api/v1/billing/statements/" + month + "/export", tenant.token());
        assertThat(csv.status()).isEqualTo(200);
        assertThat(csv.header("Content-Type")).startsWith("text/csv");
        assertThat(csv.body()).startsWith("﻿period,plan,status,line").contains("PLAN_FEE").contains("2185.00")
                .contains("USAGE_PAYMENTS,3");
        assertThat(get("/api/v1/billing/statements/2999-01", tenant.token()).errorCode()).isEqualTo("PERIOD_IN_FUTURE");
    }

    @Test
    void paymentsSortServerSideAndExportEveryMatchingRowAsCsv() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        for (int amount : new int[]{300, 100, 200}) {
            assertThat(post("/api/v1/payments", tenant.token(), payment(amount, "SETTLED")).status()).isEqualTo(201);
        }
        assertThat(post("/api/v1/payments", tenant.token(), payment(50, "FAILED")).status()).isEqualTo(201);

        Response sorted = get("/api/v1/payments?sort=AMOUNT&dir=asc&status=SETTLED&size=2", tenant.token());
        assertThat(sorted.status()).as(sorted.body()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) sorted.data().get("items");
        assertThat(items).extracting(m -> ((Number) m.get("amount")).intValue()).containsExactly(100, 200);

        Response csv = get("/api/v1/payments/export?status=SETTLED&sort=AMOUNT&dir=desc", tenant.token());
        assertThat(csv.status()).as(csv.body()).isEqualTo(200);
        List<String> lines = csv.body().lines().toList();
        assertThat(lines).hasSize(4); // header + every settled payment, not just one page
        assertThat(lines.get(1)).contains(",300");
        assertThat(lines.get(3)).contains(",100");
        assertThat(jdbc.queryForObject("SELECT details->>'rows' FROM audit_logs WHERE organization_id = ? AND action = 'DATA_EXPORTED'",
                String.class, tenant.organizationId())).isEqualTo("3");

        assertThat(get("/api/v1/payments?sort=PASSWORD", tenant.token()).status()).isEqualTo(400);
    }

    @Test
    void plansAndIndicativeFxAreAvailableToEverySignedInUser() {
        Tenant tenant = newTenant();
        Response plans = get("/api/v1/billing/plans", tenant.token());
        assertThat(plans.body()).contains("STARTER").contains("GROWTH").contains("ENTERPRISE");
        Response fx = get("/api/v1/analytics/fx", tenant.token());
        assertThat(fx.body()).contains("\"SAR\":3.75");
    }

    private Response invite(Tenant tenant, String name) {
        return post("/api/v1/users/invitations", tenant.token(), """
                {"email":"%s-%d@it.payops.test","fullName":"User %s","role":"ANALYST"}"""
                .formatted(name, tenant.organizationId(), name));
    }

    private static String payment(int amount, String outcome) {
        return """
                {"amount":%d,"currency":"SAR","providerCode":"gw","customerRef":"CUS-%d","method":"CARD",
                 "cardLast4":"4242","country":"SA","outcome":"%s","failureCode":%s,"latencyMs":300}"""
                .formatted(amount, amount, outcome, outcome.equals("FAILED") ? "\"DECLINED\"" : "null");
    }
}
