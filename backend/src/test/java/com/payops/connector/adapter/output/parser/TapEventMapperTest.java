package com.payops.connector.adapter.output.parser;

import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.NormalizedEvent;
import com.payops.connector.domain.NormalizedEvent.Kind;
import com.payops.connector.domain.ProviderPaymentState;
import com.payops.connector.domain.WebhookSignature;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class TapEventMapperTest {

    private final JacksonWebhookEventParser parser = new JacksonWebhookEventParser(JsonMapper.builder().build());

    private static final String CAPTURED = """
            {"id":"chg_TS02A5720231433Qs1w2807524","object":"charge","live_mode":false,"status":"CAPTURED",
             "amount":150.75,"currency":"SAR","threeDSecure":true,
             "reference":{"transaction":"txn_0001","order":"ORD-42","gateway":"123456789","payment":"0412231433075249"},
             "transaction":{"created":"1702133594000"},
             "response":{"code":"000","message":"Captured"},
             "card":{"first_six":"440647","last_four":"1234","brand":"MADA"},
             "source":{"id":"src_sa.mada","country":"SA"},
             "customer":{"id":"cus_TS031220231433Lr4b2807667"}}""";

    @Test
    void capturedMadaCharge() {
        NormalizedEvent e = parser.parse(ConnectorType.TAP, CAPTURED.getBytes(StandardCharsets.UTF_8));
        assertThat(e.kind()).isEqualTo(Kind.PAYMENT_STATUS);
        assertThat(e.externalEventId()).isEqualTo("chg_TS02A5720231433Qs1w2807524:CAPTURED");
        assertThat(e.externalPaymentId()).isEqualTo("chg_TS02A5720231433Qs1w2807524");
        assertThat(e.paymentState()).isEqualTo(ProviderPaymentState.CAPTURED);
        assertThat(e.amountMinor()).isEqualTo(15075L);
        assertThat(e.currency()).isEqualTo("SAR");
        assertThat(e.merchantReference()).isEqualTo("ORD-42");
        assertThat(e.cardLast4()).isEqualTo("1234");
        assertThat(e.country()).isEqualTo("SA");
    }

    @Test
    void declinedKnetChargeInThreeDecimalCurrency() {
        String body = """
                {"id":"chg_kw1","object":"charge","status":"DECLINED","amount":12.5,"currency":"KWD",
                 "response":{"code":"507","message":"Insufficient funds"}}""";
        NormalizedEvent e = parser.parse(ConnectorType.TAP, body.getBytes(StandardCharsets.UTF_8));
        assertThat(e.paymentState()).isEqualTo(ProviderPaymentState.FAILED);
        assertThat(e.amountMinor()).isEqualTo(12500L);
        assertThat(e.failureCode()).isEqualTo("507");
    }

    @Test
    void refundSucceeded() {
        String body = """
                {"id":"re_1","object":"refund","status":"REFUNDED","amount":50,"currency":"AED","charge_id":"chg_ae1"}""";
        NormalizedEvent e = parser.parse(ConnectorType.TAP, body.getBytes(StandardCharsets.UTF_8));
        assertThat(e.kind()).isEqualTo(Kind.REFUND);
        assertThat(e.externalPaymentId()).isEqualTo("chg_ae1");
        assertThat(e.refunds()).singleElement().satisfies(r -> {
            assertThat(r.externalRefundId()).isEqualTo("re_1");
            assertThat(r.amountMinor()).isEqualTo(5000L);
        });
    }

    @Test
    void hashstringIsCheckedOverTheCanonicalFields() {
        byte[] body = CAPTURED.getBytes(StandardCharsets.UTF_8);
        byte[] canonical = parser.signedPayload(ConnectorType.TAP, body);
        assertThat(new String(canonical, StandardCharsets.UTF_8)).isEqualTo(
                "x_idchg_TS02A5720231433Qs1w2807524x_amount150.75x_currencySARx_gateway_reference123456789"
                        + "x_payment_reference0412231433075249x_statusCAPTUREDx_created1702133594000");
        String secret = "tap-webhook-test-secret-not-real";
        String header = WebhookSignature.hmacHex(secret, canonical);
        assertThat(WebhookSignature.verify(ConnectorType.TAP, secret, canonical, header, null)).isTrue();
        String tampered = CAPTURED.replace("150.75", "1.00");
        assertThat(WebhookSignature.verify(ConnectorType.TAP, secret,
                parser.signedPayload(ConnectorType.TAP, tampered.getBytes(StandardCharsets.UTF_8)), header, null))
                .isFalse();
        assertThat(parser.signedPayload(ConnectorType.TAP, "not json".getBytes(StandardCharsets.UTF_8))).isEmpty();
    }
}
