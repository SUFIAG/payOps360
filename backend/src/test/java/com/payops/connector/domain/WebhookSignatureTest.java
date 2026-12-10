package com.payops.connector.domain;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookSignatureTest {

    private static final String SECRET = "whsec_test_9f8e7d6c5b4a39281706";
    private static final byte[] BODY = "{\"id\":\"evt_1\",\"type\":\"payment_intent.succeeded\"}"
            .getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private static String stripeSignature(String secret, long timestamp, byte[] body) {
        byte[] prefix = (timestamp + ".").getBytes(StandardCharsets.UTF_8);
        byte[] signed = new byte[prefix.length + body.length];
        System.arraycopy(prefix, 0, signed, 0, prefix.length);
        System.arraycopy(body, 0, signed, prefix.length, body.length);
        return WebhookSignature.hmacHex(secret, signed);
    }

    @Test
    void stripeAcceptsAValidSignature() {
        long t = NOW.getEpochSecond();
        String header = "t=" + t + ",v1=" + stripeSignature(SECRET, t, BODY);
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY, header, NOW)).isTrue();
    }

    @Test
    void stripeRejectsAWrongSecretOrTamperedBody() {
        long t = NOW.getEpochSecond();
        String header = "t=" + t + ",v1=" + stripeSignature("whsec_other_secret_value_000", t, BODY);
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY, header, NOW)).isFalse();

        String good = "t=" + t + ",v1=" + stripeSignature(SECRET, t, BODY);
        byte[] tampered = "{\"id\":\"evt_1\",\"type\":\"payment_intent.canceled\"}".getBytes(StandardCharsets.UTF_8);
        assertThat(WebhookSignature.verifyStripe(SECRET, tampered, good, NOW)).isFalse();
    }

    @Test
    void stripeRejectsAStaleOrFutureTimestamp() {
        long stale = NOW.getEpochSecond() - 301;
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY,
                "t=" + stale + ",v1=" + stripeSignature(SECRET, stale, BODY), NOW)).isFalse();
        long future = NOW.getEpochSecond() + 301;
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY,
                "t=" + future + ",v1=" + stripeSignature(SECRET, future, BODY), NOW)).isFalse();
        long edge = NOW.getEpochSecond() - 300;
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY,
                "t=" + edge + ",v1=" + stripeSignature(SECRET, edge, BODY), NOW)).isTrue();
    }

    @Test
    void stripeAcceptsAnyOfSeveralV1SignaturesDuringSecretRoll() {
        long t = NOW.getEpochSecond();
        String header = "t=" + t + ",v1=" + stripeSignature("whsec_old_secret_rolled_0001", t, BODY)
                + ",v1=" + stripeSignature(SECRET, t, BODY) + ",v0=deadbeef";
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY, header, NOW)).isTrue();
    }

    @Test
    void stripeRejectsMalformedHeaders() {
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY, null, NOW)).isFalse();
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY, "", NOW)).isFalse();
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY, "t=abc,v1=00", NOW)).isFalse();
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY, "t=" + NOW.getEpochSecond(), NOW)).isFalse();
        assertThat(WebhookSignature.verifyStripe(SECRET, BODY, "t=" + NOW.getEpochSecond() + ",v1=zz-not-hex", NOW))
                .isFalse();
    }

    @Test
    void checkoutAcceptsTheBodyHmacAndRejectsAnythingElse() {
        String signature = WebhookSignature.hmacHex(SECRET, BODY);
        assertThat(WebhookSignature.verifyCheckout(SECRET, BODY, signature)).isTrue();
        assertThat(WebhookSignature.verifyCheckout(SECRET, BODY, signature.toUpperCase())).isTrue();
        assertThat(WebhookSignature.verifyCheckout("another-secret-0000000", BODY, signature)).isFalse();
        assertThat(WebhookSignature.verifyCheckout(SECRET, "{}".getBytes(StandardCharsets.UTF_8), signature)).isFalse();
        assertThat(WebhookSignature.verifyCheckout(SECRET, BODY, null)).isFalse();
        assertThat(WebhookSignature.verifyCheckout(SECRET, BODY, "not-hex")).isFalse();
    }

    @Test
    void dispatchesByConnectorType() {
        assertThat(WebhookSignature.verify(ConnectorType.CHECKOUT, SECRET, BODY,
                WebhookSignature.hmacHex(SECRET, BODY), NOW)).isTrue();
        assertThat(WebhookSignature.verify(ConnectorType.STRIPE, SECRET, BODY,
                WebhookSignature.hmacHex(SECRET, BODY), NOW)).isFalse();
    }
}
