package com.payops.it;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** goAML profile, STR readiness and the goAML XML built from the profile and the customer's KYC data. */
class GoAmlIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @SuppressWarnings("unchecked")
    @Test
    void reportBecomesReadyOnceProfileAndKycAreCompleteAndManualModeRefusesSubmission() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        String payment = (String) post("/api/v1/payments", tenant.token(), """
                {"amount":9500,"currency":"SAR","providerCode":"gw","customerRef":"CUS-STR","method":"BANK_TRANSFER","country":"SA"}""")
                .data().get("reference");
        Long caseId = jdbc.queryForObject("""
                INSERT INTO aml_cases (organization_id, reference, customer_ref, status, severity, sla_due_at,
                       escalated_at, escalated_by_email)
                VALUES (?, ?, 'CUS-STR', 'ESCALATED', 'HIGH', now() + interval '1 day', now(), 'mlro@it') RETURNING id
                """, Long.class, tenant.organizationId(), "AML-IT-" + tenant.organizationId());
        jdbc.update("""
                INSERT INTO aml_alerts (organization_id, case_id, payment_reference, customer_ref, rule_type, severity,
                       reason, amount_sar, observed_at)
                VALUES (?, ?, ?, 'CUS-STR', 'LARGE_TRANSACTION', 'HIGH', 'Above threshold', 95000, now())
                """, tenant.organizationId(), caseId, payment);

        Response before = get("/api/v1/aml/cases/" + caseId + "/str/readiness", tenant.token());
        assertThat(before.status()).as(before.body()).isEqualTo(200);
        assertThat(before.data().get("ready")).isEqualTo(false);
        assertThat((List<String>) before.data().get("gaps")).contains("RENTITY_ID", "SUBJECT_KYC");

        Response badMode = put("/api/v1/aml/goaml/settings", tenant.token(), "{\"submissionMode\":\"HTTPS\"}");
        assertThat(badMode.status()).isEqualTo(422);
        Response settings = put("/api/v1/aml/goaml/settings", tenant.token(), """
                {"rentityId":"9001","rentityBranch":"Riyadh HQ","reportingFirstName":"Sara","reportingLastName":"Alharbi",
                 "reportingEmail":"mlro@example.com","reportingOccupation":"MLRO","currencyCodeLocal":"SAR",
                 "fundsCode":"K","transmodeCodes":{"DEFAULT":"E","BANK_TRANSFER":"B"},
                 "indicatorCodes":{"DEFAULT":"IND-OTHER","LARGE_TRANSACTION":"IND-LARGE"},"submissionMode":"MANUAL"}""");
        assertThat(settings.status()).as(settings.body()).isEqualTo(200);
        assertThat((List<String>) settings.data().get("gaps")).isEmpty();
        assertThat(put("/api/v1/kyc/profiles", tenant.token(), """
                {"customerRef":"CUS-STR","partyType":"INDIVIDUAL","fullName":"Omar Test Alqahtani",
                 "country":"SA","dateOfBirth":"1985-02-03"}""").status()).isEqualTo(200);

        Map<String, Object> ready = get("/api/v1/aml/cases/" + caseId + "/str/readiness", tenant.token()).data();
        assertThat(ready.get("ready")).as(String.valueOf(ready)).isEqualTo(true);

        Response xml = get("/api/v1/aml/cases/" + caseId + "/str?format=XML", tenant.token());
        assertThat(xml.status()).isEqualTo(200);
        assertThat(xml.body()).contains("<rentity_id>9001</rentity_id>", "<last_name>Alharbi</last_name>",
                "<transmode_code>B</transmode_code>", "<from_funds_code>K</from_funds_code>",
                "<first_name>Omar</first_name>", "<last_name>Alqahtani</last_name>", "<indicator>IND-LARGE</indicator>",
                "<transactionnumber>" + payment + "</transactionnumber>").doesNotContain("DRAFT");

        Response submit = post("/api/v1/aml/cases/" + caseId + "/str/submit", tenant.token(), "{}");
        assertThat(submit.status()).isEqualTo(422);
        assertThat(submit.body()).contains("GOAML_MANUAL_MODE");
        assertThat(get("/api/v1/aml/cases/" + caseId + "/str/submissions", tenant.token()).status()).isEqualTo(200);

        Tenant other = newTenant();
        assertThat(get("/api/v1/aml/cases/" + caseId + "/str/readiness", other.token()).status()).isEqualTo(404);
    }
}
