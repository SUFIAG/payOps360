package com.payops.connector.adapter.output.parser;

import com.payops.connector.domain.NormalizedEvent;
import com.payops.connector.domain.NormalizedEvent.Kind;
import com.payops.connector.domain.ProviderPaymentState;
import tools.jackson.databind.JsonNode;

import java.util.List;

import static com.payops.connector.adapter.output.parser.Json.country;
import static com.payops.connector.adapter.output.parser.Json.currency;
import static com.payops.connector.adapter.output.parser.Json.isoInstant;
import static com.payops.connector.adapter.output.parser.Json.number;
import static com.payops.connector.adapter.output.parser.Json.object;
import static com.payops.connector.adapter.output.parser.Json.text;

/** Checkout.com webhook events to {@link NormalizedEvent}. Payments are keyed by the {@code pay_} id. */
final class CheckoutEventMapper {

    private CheckoutEventMapper() {
    }

    static NormalizedEvent map(JsonNode root) {
        String id = text(root, "id", 255);
        String type = text(root, "type", 100);
        JsonNode data = object(root, "data");
        if (id == null || type == null || data == null) {
            throw new IllegalArgumentException("Not a Checkout.com event");
        }
        return switch (type) {
            case "payment_approved" -> payment(id, type, data, ProviderPaymentState.AUTHORIZED);
            case "payment_captured" -> payment(id, type, data, ProviderPaymentState.CAPTURED);
            case "payment_declined" -> payment(id, type, data, ProviderPaymentState.FAILED);
            case "payment_voided", "payment_canceled" -> payment(id, type, data, ProviderPaymentState.CANCELLED);
            case "payment_refunded" -> refund(id, type, data);
            case "dispute_received" -> dispute(id, type, data, Kind.DISPUTE_OPENED, null);
            case "dispute_won" -> dispute(id, type, data, Kind.DISPUTE_RESOLVED, true);
            case "dispute_lost", "dispute_accepted" -> dispute(id, type, data, Kind.DISPUTE_RESOLVED, false);
            default -> NormalizedEvent.unsupported(id, type);
        };
    }

    private static NormalizedEvent payment(String id, String type, JsonNode data, ProviderPaymentState state) {
        JsonNode source = object(data, "source");
        String country = country(text(source, "issuer_country"));
        if (country == null) {
            country = country(text(object(source, "billing_address"), "country"));
        }
        String last4 = text(source, "last4");
        boolean failed = state == ProviderPaymentState.FAILED;
        return new NormalizedEvent(id, type, Kind.PAYMENT_STATUS, text(data, "id", 255), state,
                number(data, "amount"), currency(text(data, "currency")),
                failed ? text(data, "response_code", 60) : null, failed ? text(data, "response_summary", 300) : null,
                text(data, "reference", 100), text(object(data, "customer"), "id", 100),
                last4 != null && last4.matches("\\d{4}") ? last4 : null, country, List.of(), null);
    }

    private static NormalizedEvent refund(String id, String type, JsonNode data) {
        Long amount = number(data, "amount");
        List<NormalizedEvent.RefundInfo> refunds = amount == null || amount <= 0 ? List.of()
                : List.of(new NormalizedEvent.RefundInfo(text(data, "action_id", 255), amount, false));
        return new NormalizedEvent(id, type, Kind.REFUND, text(data, "id", 255), null, null,
                currency(text(data, "currency")), null, null, null, null, null, null, refunds, null);
    }

    private static NormalizedEvent dispute(String id, String type, JsonNode data, Kind kind, Boolean won) {
        String currency = currency(text(data, "currency"));
        String reason = text(data, "reason_code", 100);
        if (reason == null) {
            reason = text(data, "category", 100);
        }
        NormalizedEvent.DisputeInfo info = new NormalizedEvent.DisputeInfo(text(data, "id", 255), reason,
                number(data, "amount"), currency, isoInstant(data, "evidence_required_by"), won);
        return new NormalizedEvent(id, type, kind, text(data, "payment_id", 255), null, null, currency, null, null,
                null, null, null, null, List.of(), info);
    }
}
