package com.payops.kyc.domain;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KycDomainTest {

    @Test
    void riskRating() {
        assertThat(RiskAssessment.of(PartyType.INDIVIDUAL, "SA", true, false, true, false, List.of(), List.of()).level())
                .isEqualTo(RiskLevel.LOW);
        assertThat(RiskAssessment.of(PartyType.INDIVIDUAL, "SA", false, false, true, false, List.of(), List.of())
                .reasons()).containsExactly("INCOMPLETE_DATA");
        assertThat(RiskAssessment.of(PartyType.BUSINESS, "SA", false, true, false, false, List.of(), List.of()).level())
                .isEqualTo(RiskLevel.MEDIUM);
        RiskAssessment pep = RiskAssessment.of(PartyType.INDIVIDUAL, "SA", true, false, true, false, List.of(),
                List.of("Jane (PEP Q1, score 0.97)"));
        assertThat(pep.level()).isEqualTo(RiskLevel.HIGH);
        assertThat(pep.pepMatch()).isTrue();
        assertThat(pep.detail()).startsWith("PEP: Jane");
        assertThat(RiskAssessment.of(PartyType.INDIVIDUAL, "IR", true, false, true, true, List.of(), List.of())
                .reasons()).containsExactly("HIGH_RISK_COUNTRY");
    }

    @Test
    void webhookSignature() {
        Instant now = Instant.parse("2026-12-10T10:00:00Z");
        byte[] body = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);
        String header = KycWebhookSignature.sign("s3cret", now.getEpochSecond(), body);
        assertThat(KycWebhookSignature.verify("s3cret", header, body, now)).isTrue();
        assertThat(KycWebhookSignature.verify("other", header, body, now)).isFalse();
        assertThat(KycWebhookSignature.verify("s3cret", header, "{\"a\":2}".getBytes(StandardCharsets.UTF_8), now))
                .isFalse();
        assertThat(KycWebhookSignature.verify("s3cret", header, body, now.plusSeconds(301))).isFalse();
        assertThat(KycWebhookSignature.verify("s3cret", "garbage", body, now)).isFalse();
    }
}
