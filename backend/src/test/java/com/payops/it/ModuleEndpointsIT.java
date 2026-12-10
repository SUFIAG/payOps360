package com.payops.it;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every module's read endpoints run their real SQL against PostgreSQL for a tenant
 * with live data. Catches broken queries, missing migrations and wiring errors in
 * modules that have no dedicated tests yet.
 */
class ModuleEndpointsIT extends IntegrationTestBase {

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/account/me", "/api/v1/account/sessions",
            "/api/v1/ai/briefing", "/api/v1/ai/insights",
            "/api/v1/alerts", "/api/v1/alerts/summary",
            "/api/v1/analytics/overview", "/api/v1/analytics/providers", "/api/v1/analytics/corridors",
            "/api/v1/analytics/failure-reasons", "/api/v1/analytics/methods", "/api/v1/analytics/risk",
            "/api/v1/analytics/timeseries",
            "/api/v1/audit", "/api/v1/audit/verify",
            "/api/v1/incidents", "/api/v1/incidents/summary", "/api/v1/incidents/sla-targets",
            "/api/v1/notifications/channels", "/api/v1/notifications/deliveries",
            "/api/v1/notifications/rules", "/api/v1/notifications/escalation-policies",
            "/api/v1/payments", "/api/v1/providers",
            "/api/v1/reconciliation/batches", "/api/v1/reconciliation/exceptions",
            "/api/v1/reconciliation/summary", "/api/v1/reconciliation/trend",
            "/api/v1/users", "/api/v1/account/preferences", "/api/v1/organization/settings",
            "/api/v1/billing/plans", "/api/v1/billing/overview", "/api/v1/billing/statements",
            "/api/v1/analytics/fx"})
    void readEndpointAnswersForATenantWithData(String path) {
        Tenant tenant = tenantWithPayments();
        Response response = get(path, tenant.token());
        assertThat(response.status()).as(path + " -> " + response.body()).isEqualTo(200);
        assertThat(response.json()).containsEntry("success", true);
    }

    @Test
    void devMailboxDoesNotExistOutsideDev() {
        Tenant tenant = newTenant();
        assertThat(get("/api/v1/dev/mailbox", tenant.token()).status()).isIn(403, 404);
    }

    private Tenant tenantWithPayments() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        for (String outcome : new String[]{"SETTLED", "FAILED", "AUTHORIZED"}) {
            Response created = post("/api/v1/payments", tenant.token(), """
                    {"amount":250,"currency":"SAR","providerCode":"gw","customerRef":"CUS-1","method":"CARD",
                     "cardLast4":"4242","country":"SA","outcome":"%s","failureCode":%s,"latencyMs":420}"""
                    .formatted(outcome, outcome.equals("FAILED") ? "\"INSUFFICIENT_FUNDS\"" : "null"));
            assertThat(created.status()).as(created.body()).isEqualTo(201);
        }
        return tenant;
    }
}
