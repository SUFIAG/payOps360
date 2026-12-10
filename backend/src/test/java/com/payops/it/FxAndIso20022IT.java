package com.payops.it;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FX table endpoints (offline built-in feed in the test profile: no network) and the
 * ISO 20022 exports.
 */
class FxAndIso20022IT extends IntegrationTestBase {

    private static final String SETTLED = """
            {"merchantReference":"ORDER-IT-1","amount":250.75,"currency":"SAR","providerCode":"gw","customerRef":"CUS-IT",
             "method":"BANK_TRANSFER","country":"SA","outcome":"SETTLED"}""";

    @Test
    void fxTableShowsSourceAndCanBeRefreshedOffline() {
        Tenant tenant = newTenant();

        Response table = get("/api/v1/analytics/fx", tenant.token());
        assertThat(table.status()).isEqualTo(200);
        assertThat(table.data()).containsEntry("base", "USD").containsEntry("indicative", true).containsKey("source");

        Response refreshed = post("/api/v1/analytics/fx/refresh", tenant.token(), "{}");
        assertThat(refreshed.status()).isEqualTo(200);
        assertThat(refreshed.data()).containsEntry("source", "BUILT_IN");
        assertThat(refreshed.data().get("asOf")).isNotNull();
        @SuppressWarnings("unchecked")
        Map<String, Object> rates = (Map<String, Object>) refreshed.data().get("rates");
        assertThat(rates.get("SAR").toString()).startsWith("3.75");
    }

    @Test
    void pacs002AndCamt053ExportSettledPayments() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        Response created = post("/api/v1/payments", tenant.token(), SETTLED);
        assertThat(created.status()).isEqualTo(201);
        String reference = (String) created.data().get("reference");

        Response pacs = get("/api/v1/payments/" + reference + "/iso20022/pacs002", tenant.token());
        assertThat(pacs.status()).isEqualTo(200);
        assertThat(pacs.header("Content-Type")).startsWith("application/xml");
        assertThat(pacs.body()).contains("urn:iso:std:iso:20022:tech:xsd:pacs.002.001.10")
                .contains("<TxSts>ACSC</TxSts>").contains("<OrgnlEndToEndId>ORDER-IT-1</OrgnlEndToEndId>")
                .contains("<OrgnlTxId>" + reference + "</OrgnlTxId>");

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        String range = "?from=" + today.minusDays(1) + "&to=" + today.plusDays(1) + "&currency=SAR";
        Response camt = get("/api/v1/reports/iso20022/camt053" + range, tenant.token());
        assertThat(camt.status()).isEqualTo(200);
        assertThat(camt.body()).contains("urn:iso:std:iso:20022:tech:xsd:camt.053.001.08")
                .contains("<TxId>" + reference + "</TxId>").contains("<CdtDbtInd>CRDT</CdtDbtInd>")
                .contains("<Cd>BOOK</Cd>");

        Response tooLong = get("/api/v1/reports/iso20022/camt053?from=2026-01-01&to=2026-03-01", tenant.token());
        assertThat(tooLong.status()).isEqualTo(422);
        assertThat(tooLong.errorCode()).isEqualTo("ISO_RANGE_INVALID");

        assertThat(get("/api/v1/payments/PAY-NOPE/iso20022/pacs002", tenant.token()).status()).isEqualTo(404);
    }
}
