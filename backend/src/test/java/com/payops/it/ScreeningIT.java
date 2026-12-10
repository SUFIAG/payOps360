package com.payops.it;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sanctions screening end to end without network access: the high-risk country rule raises a
 * hit even when no sanctions list has been downloaded.
 */
class ScreeningIT extends IntegrationTestBase {

    @Test
    @SuppressWarnings("unchecked")
    void highRiskCountryHitIsReviewedAndConfirmationCancelsThePayment() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");

        Response payment = post("/api/v1/payments", tenant.token(), """
                {"amount":250,"currency":"SAR","providerCode":"gw","customerRef":"CUS-SCR","method":"BANK_TRANSFER",
                 "country":"IR","counterpartyName":"Example Counterparty"}""");
        assertThat(payment.status()).isEqualTo(201);
        assertThat(payment.data().get("screeningStatus")).isEqualTo("POTENTIAL_MATCH");
        String reference = (String) payment.data().get("reference");

        Response open = get("/api/v1/screening/hits?status=OPEN", tenant.token());
        assertThat(open.status()).isEqualTo(200);
        List<Map<String, Object>> items = (List<Map<String, Object>>) open.data().get("items");
        Map<String, Object> hit = items.stream().filter(h -> reference.equals(h.get("paymentReference")))
                .findFirst().orElseThrow();
        assertThat(hit.get("listSource")).isEqualTo("COUNTRY");
        assertThat(hit.get("screenedName")).isEqualTo("Example Counterparty");

        Response noNote = post("/api/v1/screening/hits/" + hit.get("id") + "/review", tenant.token(),
                "{\"decision\":\"CONFIRMED\"}");
        assertThat(noNote.status()).isEqualTo(400);

        Response reviewed = post("/api/v1/screening/hits/" + hit.get("id") + "/review", tenant.token(),
                "{\"decision\":\"CONFIRMED\",\"note\":\"Counterparty located in an embargoed country\"}");
        assertThat(reviewed.status()).isEqualTo(200);
        assertThat(reviewed.data().get("paymentScreeningStatus")).isEqualTo("CONFIRMED_MATCH");
        assertThat(reviewed.data().get("paymentStatus")).isEqualTo("CANCELLED");

        Response again = post("/api/v1/screening/hits/" + hit.get("id") + "/review", tenant.token(),
                "{\"decision\":\"FALSE_POSITIVE\",\"note\":\"changed my mind\"}");
        assertThat(again.status()).isEqualTo(409);

        Response details = get("/api/v1/payments/" + reference, tenant.token());
        assertThat(((Map<String, Object>) details.data().get("payment")).get("screeningStatus"))
                .isEqualTo("CONFIRMED_MATCH");
    }

    @Test
    @SuppressWarnings("unchecked")
    void hitsAreTenantIsolatedAndCleanPaymentsAreNotFlagged() {
        Tenant first = newTenant();
        Tenant second = newTenant();
        createProvider(first, "gw");
        Response flagged = post("/api/v1/payments", first.token(), """
                {"amount":10,"currency":"SAR","providerCode":"gw","customerRef":"CUS-1","method":"BANK_TRANSFER",
                 "country":"KP"}""");
        Response clean = post("/api/v1/payments", first.token(), """
                {"amount":10,"currency":"SAR","providerCode":"gw","customerRef":"CUS-2","method":"BANK_TRANSFER",
                 "country":"SA"}""");
        assertThat(flagged.data().get("screeningStatus")).isEqualTo("POTENTIAL_MATCH");
        assertThat(clean.data().get("screeningStatus")).isEqualTo("CLEAR");

        Response otherTenant = get("/api/v1/screening/hits", second.token());
        assertThat((List<Object>) otherTenant.data().get("items")).isEmpty();
    }

    @Test
    void listStatusAndAdHocCheckAnswerWithoutDownloading() {
        Tenant tenant = newTenant();
        Response lists = get("/api/v1/screening/lists", tenant.token());
        assertThat(lists.status()).isEqualTo(200);
        assertThat(lists.data()).containsKey("lists");

        Response check = post("/api/v1/screening/check", tenant.token(), "{\"name\":\"Some Name\",\"country\":\"CU\"}");
        assertThat(check.status()).isEqualTo(200);
        assertThat(check.data().get("countryHighRisk")).isEqualTo(true);
        assertThat(check.data().get("status")).isEqualTo("POTENTIAL_MATCH");
    }
}
