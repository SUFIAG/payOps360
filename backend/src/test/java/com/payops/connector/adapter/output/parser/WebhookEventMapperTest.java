package com.payops.connector.adapter.output.parser;

import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.NormalizedEvent;
import com.payops.connector.domain.NormalizedEvent.Kind;
import com.payops.connector.domain.ProviderPaymentState;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookEventMapperTest {

    private final JacksonWebhookEventParser parser = new JacksonWebhookEventParser(JsonMapper.builder().build());

    private NormalizedEvent parse(ConnectorType type, String sample) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/webhooks/" + sample)) {
            assertThat(in).as(sample).isNotNull();
            return parser.parse(type, in.readAllBytes());
        }
    }

    @Test
    void stripeSucceededPaymentIntent() throws IOException {
        NormalizedEvent e = parse(ConnectorType.STRIPE, "stripe/payment_intent.succeeded.json");
        assertThat(e.externalEventId()).isEqualTo("evt_3QaT7mJ2eZvKYlo21AbCdEfG");
        assertThat(e.kind()).isEqualTo(Kind.PAYMENT_STATUS);
        assertThat(e.paymentState()).isEqualTo(ProviderPaymentState.CAPTURED);
        assertThat(e.externalPaymentId()).isEqualTo("pi_3QaT7mJ2eZvKYlo21h8xYz9W");
        assertThat(e.amountMinor()).isEqualTo(15075L);
        assertThat(e.currency()).isEqualTo("SAR");
        assertThat(e.merchantReference()).isEqualTo("ORD-20261207-0042");
        assertThat(e.customerRef()).isEqualTo("cus_RkY2pQe8sT3vWx");
    }

    @Test
    void stripeFailedPaymentIntentCarriesTheDeclineCode() throws IOException {
        NormalizedEvent e = parse(ConnectorType.STRIPE, "stripe/payment_intent.payment_failed.json");
        assertThat(e.paymentState()).isEqualTo(ProviderPaymentState.FAILED);
        assertThat(e.failureCode()).isEqualTo("insufficient_funds");
        assertThat(e.failureMessage()).isEqualTo("Your card has insufficient funds.");
        assertThat(e.amountMinor()).isEqualTo(4999L);
        assertThat(e.currency()).isEqualTo("USD");
    }

    @Test
    void stripeCapturableUpdateIsAnAuthorisation() throws IOException {
        NormalizedEvent e = parse(ConnectorType.STRIPE, "stripe/payment_intent.amount_capturable_updated.json");
        assertThat(e.paymentState()).isEqualTo(ProviderPaymentState.AUTHORIZED);
        assertThat(e.amountMinor()).isEqualTo(125000L);
        assertThat(e.currency()).isEqualTo("KWD");
        assertThat(e.merchantReference()).isEqualTo("INV-77");
    }

    @Test
    void stripeRefundListKeepsOnlySucceededRefunds() throws IOException {
        NormalizedEvent e = parse(ConnectorType.STRIPE, "stripe/charge.refunded.json");
        assertThat(e.kind()).isEqualTo(Kind.REFUND);
        assertThat(e.externalPaymentId()).isEqualTo("pi_3QaT7mJ2eZvKYlo21h8xYz9W");
        assertThat(e.refunds()).containsExactly(
                new NormalizedEvent.RefundInfo("re_3QaTB2J2eZvKYlo21rF1", 5000, false));
    }

    @Test
    void stripeRefundWithoutListFallsBackToTheRunningTotal() throws IOException {
        NormalizedEvent e = parse(ConnectorType.STRIPE, "stripe/charge.refunded.total-only.json");
        assertThat(e.refunds()).containsExactly(new NormalizedEvent.RefundInfo(null, 15075, true));
        assertThat(e.currency()).isEqualTo("SAR");
    }

    @Test
    void stripeDisputes() throws IOException {
        NormalizedEvent opened = parse(ConnectorType.STRIPE, "stripe/charge.dispute.created.json");
        assertThat(opened.kind()).isEqualTo(Kind.DISPUTE_OPENED);
        assertThat(opened.externalPaymentId()).isEqualTo("pi_3QaT7mJ2eZvKYlo21h8xYz9W");
        assertThat(opened.dispute().externalDisputeId()).isEqualTo("dp_1QaTC4J2eZvKYlo2Xy7Zq0Rs");
        assertThat(opened.dispute().reasonCode()).isEqualTo("fraudulent");
        assertThat(opened.dispute().amountMinor()).isEqualTo(15075L);
        assertThat(opened.dispute().dueBy()).isEqualTo(Instant.ofEpochSecond(1766102399));

        NormalizedEvent closed = parse(ConnectorType.STRIPE, "stripe/charge.dispute.closed.json");
        assertThat(closed.kind()).isEqualTo(Kind.DISPUTE_RESOLVED);
        assertThat(closed.dispute().won()).isFalse();
        assertThat(closed.externalPaymentId()).as("expanded payment_intent object")
                .isEqualTo("pi_3QaT7mJ2eZvKYlo21h8xYz9W");
    }

    @Test
    void stripeUnknownTypesAreUnsupported() throws IOException {
        NormalizedEvent e = parse(ConnectorType.STRIPE, "stripe/customer.created.json");
        assertThat(e.kind()).isEqualTo(Kind.UNSUPPORTED);
        assertThat(e.eventType()).isEqualTo("customer.created");
    }

    @Test
    void checkoutPaymentLifecycle() throws IOException {
        NormalizedEvent approved = parse(ConnectorType.CHECKOUT, "checkout/payment_approved.json");
        assertThat(approved.paymentState()).isEqualTo(ProviderPaymentState.AUTHORIZED);
        assertThat(approved.externalPaymentId()).isEqualTo("pay_mbabizu24mvu3mela5njyhpit4");
        assertThat(approved.amountMinor()).isEqualTo(25000L);
        assertThat(approved.currency()).isEqualTo("AED");
        assertThat(approved.cardLast4()).isEqualTo("4242");
        assertThat(approved.country()).isEqualTo("AE");
        assertThat(approved.merchantReference()).isEqualTo("ORD-5023-4E89");
        assertThat(approved.customerRef()).isEqualTo("cus_udst2tfldj6upmye2reztkmm4i");

        NormalizedEvent captured = parse(ConnectorType.CHECKOUT, "checkout/payment_captured.json");
        assertThat(captured.paymentState()).isEqualTo(ProviderPaymentState.CAPTURED);

        NormalizedEvent declined = parse(ConnectorType.CHECKOUT, "checkout/payment_declined.json");
        assertThat(declined.paymentState()).isEqualTo(ProviderPaymentState.FAILED);
        assertThat(declined.failureCode()).isEqualTo("20051");
        assertThat(declined.failureMessage()).isEqualTo("Insufficient Funds");
        assertThat(declined.country()).isEqualTo("BH");
        assertThat(declined.currency()).isEqualTo("BHD");
    }

    @Test
    void checkoutRefundsAndDisputes() throws IOException {
        NormalizedEvent refunded = parse(ConnectorType.CHECKOUT, "checkout/payment_refunded.json");
        assertThat(refunded.kind()).isEqualTo(Kind.REFUND);
        assertThat(refunded.refunds()).containsExactly(
                new NormalizedEvent.RefundInfo("act_r6m3dl3e4zlehoz4yd35xm7u3m", 10000, false));

        NormalizedEvent received = parse(ConnectorType.CHECKOUT, "checkout/dispute_received.json");
        assertThat(received.kind()).isEqualTo(Kind.DISPUTE_OPENED);
        assertThat(received.externalPaymentId()).isEqualTo("pay_mbabizu24mvu3mela5njyhpit4");
        assertThat(received.dispute().reasonCode()).isEqualTo("10.4");
        assertThat(received.dispute().dueBy()).isEqualTo(Instant.parse("2026-12-24T23:59:59Z"));

        NormalizedEvent won = parse(ConnectorType.CHECKOUT, "checkout/dispute_won.json");
        assertThat(won.kind()).isEqualTo(Kind.DISPUTE_RESOLVED);
        assertThat(won.dispute().won()).isTrue();
    }

    @Test
    void malformedPayloadsAreRejected() {
        assertThatThrownBy(() -> parser.parse(ConnectorType.STRIPE, "not json".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse(ConnectorType.CHECKOUT, "[1,2]".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse(ConnectorType.STRIPE, "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
