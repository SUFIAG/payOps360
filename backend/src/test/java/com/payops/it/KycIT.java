package com.payops.it;

import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import com.payops.kyc.domain.KycWebhookSignature;
import com.payops.kyc.domain.SumsubWebhook;
import com.payops.screening.application.service.SanctionsIndexHolder;
import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.SanctionsEntry;
import com.payops.screening.domain.SanctionsIndex;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** KYC profiles: risk rating, PEP screening, four-eyes EDD sign-off and the signed vendor webhook. */
class KycIT extends IntegrationTestBase {

    @Autowired
    SanctionsIndexHolder indexHolder;
    @Autowired
    JdbcTemplate jdbc;

    private String secondAdmin(Tenant tenant) {
        String email = "checker-" + UUID.randomUUID().toString().substring(0, 8) + "@it.payops.test";
        users.save(User.register(tenant.organizationId(), email, "IT Checker", passwordHasher.hash(PASSWORD), Role.ADMIN,
                false, clock.instant()));
        return (String) post("/api/v1/auth/login", null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}").data().get("accessToken");
    }

    @Test
    void pepMatchMakesHighRiskAndNeedsASecondPersonToVerify() {
        SanctionsIndex previous = indexHolder.index();
        try {
            ReflectionTestUtils.invokeMethod(indexHolder, "replace", SanctionsIndex.build(List.of(
                    new SanctionsEntry(ListSource.PEP, "Q-IT-1", EntryType.INDIVIDUAL, "Khalid Testperson Alfaraj",
                            List.of(), List.of("sa")))), -1L, clock.instant());
            Tenant tenant = newTenant();
            Response created = put("/api/v1/kyc/profiles", tenant.token(), """
                    {"customerRef":"CUS-PEP","partyType":"INDIVIDUAL","fullName":"Khalid Testperson Alfaraj",
                     "country":"SA","dateOfBirth":"1970-05-01"}""");
            assertThat(created.status()).as(created.body()).isEqualTo(200);
            assertThat(created.data().get("riskLevel")).isEqualTo("HIGH");
            assertThat(created.data().get("pepMatch")).isEqualTo(true);
            assertThat(created.data().get("status")).isEqualTo("PENDING");
            long id = ((Number) created.data().get("id")).longValue();

            Response self = post("/api/v1/kyc/profiles/" + id + "/decision", tenant.token(),
                    "{\"decision\":\"VERIFY\",\"note\":\"Source of funds: salary\"}");
            assertThat(self.status()).isEqualTo(409);
            assertThat(self.errorCode()).isEqualTo("FOUR_EYES_REQUIRED");

            String checker = secondAdmin(tenant);
            Response noNote = post("/api/v1/kyc/profiles/" + id + "/decision", checker, "{\"decision\":\"VERIFY\"}");
            assertThat(noNote.status()).isEqualTo(422);
            Response verified = post("/api/v1/kyc/profiles/" + id + "/decision", checker,
                    "{\"decision\":\"VERIFY\",\"note\":\"EDD done: source of funds salary, senior approval\"}");
            assertThat(verified.status()).as(verified.body()).isEqualTo(200);
            assertThat(verified.data().get("status")).isEqualTo("VERIFIED");
            assertThat(verified.data().get("nextReviewAt")).isNotNull();

            Response events = get("/api/v1/kyc/profiles/" + id + "/events", tenant.token());
            assertThat(events.body()).contains("CREATED").contains("VERIFIED");
            assertThat(get("/api/v1/kyc/customers/CUS-PEP", tenant.token()).data().get("status")).isEqualTo("VERIFIED");
        } finally {
            ReflectionTestUtils.invokeMethod(indexHolder, "replace", previous, indexHolder.versionId(),
                    indexHolder.loadedAt());
        }
    }

    @Test
    void pepEntriesAreAcceptedByTheDatabase() {
        jdbc.update("INSERT INTO sanctions_entries (list_source, list_ref, entry_type, primary_name, normalized_name, "
                + "loaded_at) VALUES ('PEP', 'Q-IT-DB', 'INDIVIDUAL', 'X', 'x', now())");
        jdbc.update("DELETE FROM sanctions_entries WHERE list_ref = 'Q-IT-DB'");
    }

    @Test
    void signedVendorWebhookVerifiesLowRiskCustomerAndRejectsBadSignatures() {
        Tenant tenant = newTenant();
        Response settings = post("/api/v1/kyc/webhook/rotate", tenant.token(), "{}");
        assertThat(settings.status()).as(settings.body()).isEqualTo(200);
        String path = (String) settings.data().get("path");
        String secret = (String) settings.data().get("secret");
        assertThat(get("/api/v1/kyc/webhook", tenant.token()).data().get("secret")).isNull();

        String body = """
                {"eventId":"evt-1","customerRef":"CUS-WH","status":"VERIFIED","provider":"acme-kyc",
                 "providerRef":"chk_123","fullName":"Sara Ordinary","partyType":"INDIVIDUAL","country":"SA",
                 "dateOfBirth":"1990-02-02"}""";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        long t = clock.instant().getEpochSecond();

        Response forged = post(path, null, body, Map.of(KycWebhookSignature.HEADER, "t=" + t + ",v1=" + "0".repeat(64)));
        assertThat(forged.status()).isEqualTo(401);

        Map<String, String> signed = Map.of(KycWebhookSignature.HEADER, KycWebhookSignature.sign(secret, t, bytes));
        Response accepted = post(path, null, body, signed);
        assertThat(accepted.status()).as(accepted.body()).isEqualTo(200);
        assertThat(accepted.data().get("status")).isEqualTo("APPLIED");
        Response replay = post(path, null, body, signed);
        assertThat(replay.data().get("status")).isEqualTo("DUPLICATE");

        Response profile = get("/api/v1/kyc/customers/CUS-WH", tenant.token());
        // No list loaded in tests: the customer is MEDIUM (NOT_SCREENED), so the vendor's verdict applies.
        assertThat(profile.data().get("status")).as(profile.body()).isEqualTo("VERIFIED");
        assertThat(profile.data().get("provider")).isEqualTo("acme-kyc");

        // High-risk country: the vendor's VERIFIED does not skip enhanced due diligence.
        String high = """
                {"eventId":"evt-2","customerRef":"CUS-IR","status":"VERIFIED","provider":"acme-kyc",
                 "fullName":"Someone Abroad","country":"IR","dateOfBirth":"1980-01-01"}""";
        byte[] highBytes = high.getBytes(StandardCharsets.UTF_8);
        post(path, null, high, Map.of(KycWebhookSignature.HEADER, KycWebhookSignature.sign(secret, t, highBytes)));
        Response highProfile = get("/api/v1/kyc/customers/CUS-IR", tenant.token());
        assertThat(highProfile.data().get("riskLevel")).isEqualTo("HIGH");
        assertThat(highProfile.data().get("status")).isEqualTo("PENDING");

        // Another tenant cannot see the profile.
        assertThat(get("/api/v1/kyc/customers/CUS-WH", newTenant().token()).status()).isEqualTo(404);
    }

    @Test
    void sumsubNativeWebhookAppliesReviewsWithItsOwnSignature() {
        Tenant tenant = newTenant();
        Response settings = post("/api/v1/kyc/webhook/rotate", tenant.token(), "{}");
        String path = settings.data().get("path") + "/sumsub";
        String secret = (String) settings.data().get("secret");
        Response created = put("/api/v1/kyc/profiles", tenant.token(), """
                {"customerRef":"CUS-SS","partyType":"INDIVIDUAL","fullName":"Lina Normal","country":"SA",
                 "dateOfBirth":"1991-03-03"}""");
        assertThat(created.status()).as(created.body()).isLessThan(300);

        String now = java.time.LocalDateTime.ofInstant(clock.instant(), java.time.ZoneOffset.UTC)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"));
        String body = """
                {"applicantId":"5cb56e8e0a975a35f333cb83","externalUserId":"CUS-SS","type":"applicantReviewed",
                 "reviewStatus":"completed","createdAtMs":"%s","reviewResult":{"reviewAnswer":"GREEN"}}"""
                .formatted(now);
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);

        Response forged = post(path, null, body, Map.of(SumsubWebhook.DIGEST_HEADER, "0".repeat(64),
                SumsubWebhook.ALG_HEADER, "HMAC_SHA256_HEX"));
        assertThat(forged.status()).isEqualTo(401);

        Map<String, String> signed = Map.of(SumsubWebhook.DIGEST_HEADER,
                SumsubWebhook.sign(secret, "HMAC_SHA256_HEX", bytes), SumsubWebhook.ALG_HEADER, "HMAC_SHA256_HEX");
        Response accepted = post(path, null, body, signed);
        assertThat(accepted.status()).as(accepted.body()).isEqualTo(200);
        assertThat(accepted.data().get("status")).isEqualTo("APPLIED");
        assertThat(post(path, null, body, signed).data().get("status")).isEqualTo("DUPLICATE");

        Response profile = get("/api/v1/kyc/customers/CUS-SS", tenant.token());
        assertThat(profile.data().get("status")).as(profile.body()).isEqualTo("VERIFIED");
        assertThat(profile.data().get("provider")).isEqualTo("sumsub");

        // Unknown customer: Sumsub sends no name, so nothing is created.
        String unknown = body.replace("CUS-SS", "CUS-NOPE").replace("5cb5", "6cb5");
        byte[] unknownBytes = unknown.getBytes(StandardCharsets.UTF_8);
        Response ignored = post(path, null, unknown, Map.of(SumsubWebhook.DIGEST_HEADER,
                SumsubWebhook.sign(secret, "HMAC_SHA512_HEX", unknownBytes), SumsubWebhook.ALG_HEADER, "HMAC_SHA512_HEX"));
        assertThat(ignored.data().get("status")).as(ignored.body()).isEqualTo("IGNORED");
        assertThat(get("/api/v1/kyc/customers/CUS-NOPE", tenant.token()).status()).isEqualTo(404);
    }
}
