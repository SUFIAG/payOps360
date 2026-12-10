package com.payops.connector.adapter.output.parser;

import com.payops.connector.domain.NormalizedEvent;
import com.payops.connector.domain.NormalizedEvent.Kind;
import com.payops.connector.domain.ProviderPaymentState;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

import static com.payops.connector.adapter.output.parser.Json.currency;
import static com.payops.connector.adapter.output.parser.Json.epochSeconds;
import static com.payops.connector.adapter.output.parser.Json.number;
import static com.payops.connector.adapter.output.parser.Json.object;
import static com.payops.connector.adapter.output.parser.Json.text;

/**
 * Stripe events (payment intents, charges and disputes) to {@link NormalizedEvent}. Payments are
 * keyed by the PaymentIntent id; charge and dispute objects carry it in {@code payment_intent}.
 */
final class StripeEventMapper {

    private StripeEventMapper() {
    }

    static NormalizedEvent map(JsonNode root) {
        String id = text(root, "id", 255);
        String type = text(root, "type", 100);
        JsonNode object = object(object(root, "data"), "object");
        if (id == null || type == null || object == null) {
            throw new IllegalArgumentException("Not a Stripe event");
        }
        return switch (type) {
            case "payment_intent.created" -> payment(id, type, object, ProviderPaymentState.INITIATED);
            case "payment_intent.amount_capturable_updated" -> payment(id, type, object, ProviderPaymentState.AUTHORIZED);
            case "payment_intent.succeeded" -> payment(id, type, object, ProviderPaymentState.CAPTURED);
            case "payment_intent.payment_failed" -> payment(id, type, object, ProviderPaymentState.FAILED);
            case "payment_intent.canceled" -> payment(id, type, object, ProviderPaymentState.CANCELLED);
            case "charge.refunded" -> refund(id, type, object);
            case "charge.dispute.created" -> dispute(id, type, object, Kind.DISPUTE_OPENED, null);
            case "charge.dispute.closed" -> {
                String status = text(object, "status");
                if ("won".equals(status) || "warning_closed".equals(status)) {
                    yield dispute(id, type, object, Kind.DISPUTE_RESOLVED, true);
                }
                if ("lost".equals(status)) {
                    yield dispute(id, type, object, Kind.DISPUTE_RESOLVED, false);
                }
                yield NormalizedEvent.unsupported(id, type);
            }
            default -> NormalizedEvent.unsupported(id, type);
        };
    }

    private static NormalizedEvent payment(String id, String type, JsonNode pi, ProviderPaymentState state) {
        JsonNode metadata = object(pi, "metadata");
        String merchantReference = text(metadata, "order_id", 100);
        if (merchantReference == null) {
            merchantReference = text(metadata, "merchant_reference", 100);
        }
        String failureCode = null;
        String failureMessage = null;
        if (state == ProviderPaymentState.FAILED) {
            JsonNode error = object(pi, "last_payment_error");
            failureCode = text(error, "decline_code", 60);
            if (failureCode == null) {
                failureCode = text(error, "code", 60);
            }
            failureMessage = text(error, "message", 300);
        }
        Long amount = number(pi, "amount_received");
        if (amount == null || amount == 0) {
            amount = number(pi, "amount");
        }
        return new NormalizedEvent(id, type, Kind.PAYMENT_STATUS, text(pi, "id", 255), state, amount,
                currency(text(pi, "currency")), failureCode, failureMessage, merchantReference,
                text(pi, "customer", 100), null, null, List.of(), null);
    }

    private static NormalizedEvent refund(String id, String type, JsonNode charge) {
        List<NormalizedEvent.RefundInfo> refunds = new ArrayList<>();
        JsonNode list = object(charge, "refunds");
        JsonNode data = list == null ? null : list.get("data");
        if (data != null && data.isArray() && !data.isEmpty()) {
            for (JsonNode refund : data) {
                String status = text(refund, "status");
                Long amount = number(refund, "amount");
                if (amount != null && amount > 0 && (status == null || "succeeded".equals(status))) {
                    refunds.add(new NormalizedEvent.RefundInfo(text(refund, "id", 255), amount, false));
                }
            }
        } else {
            Long total = number(charge, "amount_refunded");
            if (total != null && total > 0) {
                refunds.add(new NormalizedEvent.RefundInfo(null, total, true));
            }
        }
        return new NormalizedEvent(id, type, Kind.REFUND, paymentIntentOf(charge), null, null,
                currency(text(charge, "currency")), null, null, null, null, null, null, refunds, null);
    }

    private static NormalizedEvent dispute(String id, String type, JsonNode dispute, Kind kind, Boolean won) {
        String currency = currency(text(dispute, "currency"));
        NormalizedEvent.DisputeInfo info = new NormalizedEvent.DisputeInfo(text(dispute, "id", 255),
                text(dispute, "reason", 100), number(dispute, "amount"), currency,
                epochSeconds(object(dispute, "evidence_details"), "due_by"), won);
        return new NormalizedEvent(id, type, kind, paymentIntentOf(dispute), null, null, currency, null, null, null,
                null, null, null, List.of(), info);
    }

    /** {@code payment_intent} is a string id, or an object when the field was expanded. */
    private static String paymentIntentOf(JsonNode object) {
        JsonNode expanded = object(object, "payment_intent");
        return expanded != null ? text(expanded, "id", 255) : text(object, "payment_intent", 255);
    }
}
