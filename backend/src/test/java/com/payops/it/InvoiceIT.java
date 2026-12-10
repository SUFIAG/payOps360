package com.payops.it;

import com.payops.billing.application.port.input.InvoiceIssuanceUseCase;
import com.payops.identity.domain.Organization;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tax invoices from frozen statements: numbering, ZATCA QR, buyer profile, payment, credit note, immutability. */
class InvoiceIT extends IntegrationTestBase {

    private static final String OPERATOR_SLUG = "it-platform-operator";

    @Autowired
    InvoiceIssuanceUseCase issuance;
    @Autowired
    JdbcTemplate jdbc;

    private String operatorToken() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM organizations WHERE slug = ?", Long.class, OPERATOR_SLUG);
        long org = ids.isEmpty() ? organizations.save(new Organization(null, UUID.randomUUID(), "IT Platform Operator",
                OPERATOR_SLUG, false, false, "SAR")).id() : ids.get(0);
        String email = "operator-" + UUID.randomUUID().toString().substring(0, 8) + "@it.payops.test";
        users.save(User.register(org, email, "IT Operator", passwordHasher.hash(PASSWORD), Role.ADMIN, false,
                clock.instant()));
        return (String) post("/api/v1/auth/login", null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}").data().get("accessToken");
    }

    @SuppressWarnings("unchecked")
    @Test
    void frozenStatementBecomesAStandardTaxInvoiceThatIsPaidOrCreditedButNeverEdited() {
        Tenant tenant = newTenant();
        Response badVat = put("/api/v1/billing/profile", tenant.token(),
                "{\"legalName\":\"Buyer Co\",\"vatNumber\":\"123\",\"country\":\"SA\"}");
        assertThat(badVat.status()).isEqualTo(422);
        Response profile = put("/api/v1/billing/profile", tenant.token(), """
                {"legalName":"Buyer Trading Co","vatNumber":"300000000000003","crNumber":"1010101010",
                 "addressLine":"Olaya St","city":"Riyadh","country":"SA"}""");
        assertThat(profile.status()).as(profile.body()).isEqualTo(200);

        jdbc.update("""
                INSERT INTO billing_statements (organization_id, period_month, plan_code, currency, payments, ai_tokens,
                       seats, subtotal_halalas, vat_halalas, total_halalas, lines)
                VALUES (?, DATE '2026-11-01', 'GROWTH', 'SAR', 1200, 0, 3, 100000, 15000, 115000,
                        '[{"code":"PLAN_FEE","quantity":1,"unitPriceMinor":100000,"amountMinor":100000}]'::jsonb)
                """, tenant.organizationId());
        assertThat(issuance.issuePending()).isGreaterThanOrEqualTo(1);
        issuance.issuePending(); // idempotent

        Response list = get("/api/v1/billing/invoices", tenant.token());
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        List<Map<String, Object>> invoices = (List<Map<String, Object>>) list.json().get("data");
        assertThat(invoices).hasSize(1);
        Map<String, Object> invoice = invoices.get(0);
        assertThat((String) invoice.get("number")).matches("INV-\\d{4}-\\d{6}");
        assertThat(invoice.get("invoiceType")).isEqualTo("STANDARD");
        assertThat(((Number) invoice.get("totalMinor")).longValue()).isEqualTo(115000);
        assertThat(((Map<String, Object>) invoice.get("buyer")).get("vatNumber")).isEqualTo("300000000000003");

        byte[] tlv = Base64.getDecoder().decode((String) invoice.get("qrTlv"));
        assertThat(tlv[0]).isEqualTo((byte) 1);
        String decoded = new String(tlv, StandardCharsets.UTF_8);
        assertThat(decoded).contains("PayOps360 IT Seller LLC").contains("310000000000003").contains("1150.00")
                .contains("150.00");

        long id = ((Number) invoice.get("id")).longValue();
        Response notOperator = post("/api/v1/billing/operator/invoices/" + id + "/paid", tenant.token(),
                "{\"paymentReference\":\"x\"}");
        assertThat(notOperator.status()).isEqualTo(409);
        assertThat(notOperator.errorCode()).isEqualTo("NOT_PLATFORM_OPERATOR");

        String operator = operatorToken();
        Response paid = post("/api/v1/billing/operator/invoices/" + id + "/paid", operator,
                "{\"paymentReference\":\"SARIE-2026-0001\"}");
        assertThat(paid.status()).as(paid.body()).isEqualTo(200);
        assertThat(paid.data().get("status")).isEqualTo("PAID");

        Response credit = post("/api/v1/billing/operator/invoices/" + id + "/void", operator,
                "{\"reason\":\"Plan billed in error\"}");
        assertThat(credit.status()).as(credit.body()).isEqualTo(200);
        assertThat((String) credit.data().get("number")).startsWith("CN-");
        assertThat(((Number) credit.data().get("originalInvoiceId")).longValue()).isEqualTo(id);
        assertThat(get("/api/v1/billing/invoices/" + id, tenant.token()).data().get("status")).isEqualTo("VOIDED");
        Response again = post("/api/v1/billing/operator/invoices/" + id + "/void", operator, "{\"reason\":\"again\"}");
        assertThat(again.status()).isEqualTo(409);

        Response revenue = get("/api/v1/billing/operator/revenue?year=2026", operator);
        assertThat(revenue.status()).as(revenue.body()).isEqualTo(200);
        assertThat(revenue.body()).contains("2026-11");

        // The other tenant sees none of it.
        assertThat((List<?>) get("/api/v1/billing/invoices", newTenant().token()).json().get("data")).isEmpty();

        assertThatThrownBy(() -> jdbc.update("UPDATE invoices SET total_minor = 1, subtotal_minor = 1, vat_minor = 0 "
                + "WHERE id = ?", id)).hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM invoices WHERE id = ?", id))
                .hasMessageContaining("not allowed");
    }
}
