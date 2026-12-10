package com.payops.kyc.domain;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class SumsubWebhookTest {

    private static final byte[] BODY = "{\"type\":\"applicantReviewed\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void verifiesEachSupportedAlgorithmAndRefusesTampering() {
        for (String alg : new String[] {"HMAC_SHA256_HEX", "HMAC_SHA512_HEX", "HMAC_SHA1_HEX", null}) {
            String digest = SumsubWebhook.sign("key", alg, BODY);
            assertThat(SumsubWebhook.verify("key", digest, alg, BODY)).as(alg).isTrue();
            assertThat(SumsubWebhook.verify("key", digest.toUpperCase(), alg, BODY)).as(alg).isTrue();
            assertThat(SumsubWebhook.verify("other", digest, alg, BODY)).as(alg).isFalse();
            assertThat(SumsubWebhook.verify("key", digest, alg, "{}".getBytes(StandardCharsets.UTF_8))).as(alg).isFalse();
        }
        String digest = SumsubWebhook.sign("key", "HMAC_SHA256_HEX", BODY);
        assertThat(SumsubWebhook.verify("key", digest, "MD5", BODY)).isFalse();
        assertThat(SumsubWebhook.verify("key", null, "HMAC_SHA256_HEX", BODY)).isFalse();
        // A SHA-256 digest does not pass as SHA-512.
        assertThat(SumsubWebhook.verify("key", digest, "HMAC_SHA512_HEX", BODY)).isFalse();
    }

    @Test
    void mapsSumsubEventsToVerdicts() {
        assertThat(SumsubWebhook.verdict("applicantReviewed", "GREEN", null)).contains("VERIFIED");
        assertThat(SumsubWebhook.verdict("applicantReviewed", "RED", "FINAL")).contains("REJECTED");
        assertThat(SumsubWebhook.verdict("applicantReviewed", "RED", null)).contains("REJECTED");
        assertThat(SumsubWebhook.verdict("applicantReviewed", "RED", "RETRY")).contains("PENDING");
        assertThat(SumsubWebhook.verdict("applicantOnHold", null, null)).contains("PENDING");
        assertThat(SumsubWebhook.verdict("applicantCreated", null, null)).isEmpty();
        assertThat(SumsubWebhook.verdict("applicantReviewed", null, null)).isEmpty();
        assertThat(SumsubWebhook.eventKey("a".repeat(200), "t", "x")).hasSize(120);
    }
}
