package com.payops.connector.adapter.output.parser;

import com.payops.connector.domain.MinorUnits;
import com.payops.connector.domain.NormalizedEvent;
import com.payops.connector.domain.NormalizedEvent.Kind;
import com.payops.connector.domain.ProviderPaymentState;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import static com.payops.connector.adapter.output.parser.Json.country;
import static com.payops.connector.adapter.output.parser.Json.currency;
import static com.payops.connector.adapter.output.parser.Json.object;
import static com.payops.connector.adapter.output.parser.Json.text;

/**
 * Tap Payments webhooks. Tap posts the charge, authorize or refund object itself; there is no
 * separate event id, so the event id is {@code <object id>:<status>} (one event per state change).
 * Amounts are decimals in major units and are converted with the currency's ISO 4217 exponent
 * (2 for SAR and AED, 3 for KWD, BHD and OMR).
 */
final class TapEventMapper {

    private TapEventMapper() {
    }

    static NormalizedEvent map(JsonNode root) {
        String id = text(root, "id", 255);
        String object = text(root, "object", 40);
        String status = text(root, "status", 40);
        if (id == null || status == null) {
            throw new IllegalArgumentException("Not a Tap object");
        }
        String eventId = id + ":" + status;
        String type = (object == null ? "charge" : object) + "." + status.toLowerCase(Locale.ROOT);
        if ("refund".equals(object)) {
            return refund(eventId, type, root, status);
        }
        ProviderPaymentState state = switch (status) {
            case "INITIATED", "IN_PROGRESS" -> ProviderPaymentState.INITIATED;
            case "AUTHORIZED" -> ProviderPaymentState.AUTHORIZED;
            case "CAPTURED" -> ProviderPaymentState.CAPTURED;
            case "DECLINED", "FAILED", "RESTRICTED", "TIMEDOUT", "ABANDONED", "UNKNOWN" -> ProviderPaymentState.FAILED;
            case "CANCELLED", "VOID" -> ProviderPaymentState.CANCELLED;
            default -> null;
        };
        if (state == null) {
            return NormalizedEvent.unsupported(eventId, type);
        }
        String currency = currency(text(root, "currency"));
        JsonNode response = object(root, "response");
        JsonNode card = object(root, "card");
        String last4 = text(card, "last_four");
        if (last4 == null) {
            last4 = text(card, "last4");
        }
        JsonNode reference = object(root, "reference");
        String merchantRef = text(reference, "order", 100);
        if (merchantRef == null) {
            merchantRef = text(reference, "transaction", 100);
        }
        boolean failed = state == ProviderPaymentState.FAILED;
        String country = country(text(object(root, "source"), "country"));
        if (country == null) {
            country = country(text(card, "country"));
        }
        return new NormalizedEvent(eventId, type, Kind.PAYMENT_STATUS, id, state, minor(root, currency), currency,
                failed ? text(response, "code", 60) : null, failed ? text(response, "message", 300) : null,
                merchantRef, text(object(root, "customer"), "id", 100),
                last4 != null && last4.matches("\\d{4}") ? last4 : null, country, List.of(), null);
    }

    private static NormalizedEvent refund(String eventId, String type, JsonNode root, String status) {
        String currency = currency(text(root, "currency"));
        Long amount = minor(root, currency);
        boolean done = "SUCCEEDED".equals(status) || "REFUNDED".equals(status);
        List<NormalizedEvent.RefundInfo> refunds = !done || amount == null || amount <= 0 ? List.of()
                : List.of(new NormalizedEvent.RefundInfo(text(root, "id", 255), amount, false));
        return new NormalizedEvent(eventId, type, Kind.REFUND, text(root, "charge_id", 255), null, null, currency,
                null, null, null, null, null, null, refunds, null);
    }

    /**
     * The string Tap signs in the {@code hashstring} header. The amount is written with the currency's
     * decimals (Tap rounds it the same way before hashing).
     */
    static byte[] canonical(JsonNode root) {
        String currency = text(root, "currency");
        JsonNode reference = object(root, "reference");
        JsonNode transaction = object(root, "transaction");
        String amount = "";
        JsonNode amountNode = root.get("amount");
        if (amountNode != null && amountNode.isNumber() && currency != null) {
            int digits = currency(currency) == null ? 2 : MinorUnits.exponent(currency(currency));
            amount = amountNode.decimalValue().setScale(digits, RoundingMode.HALF_UP).toPlainString();
        }
        String s = "x_id" + nz(text(root, "id"))
                + "x_amount" + amount
                + "x_currency" + nz(currency)
                + "x_gateway_reference" + nz(text(reference, "gateway"))
                + "x_payment_reference" + nz(text(reference, "payment"))
                + "x_status" + nz(text(root, "status"))
                + "x_created" + nz(created(transaction));
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String created(JsonNode transaction) {
        if (transaction == null) {
            return null;
        }
        JsonNode created = transaction.get("created");
        if (created == null || created.isNull()) {
            return null;
        }
        return created.isNumber() ? created.asString() : created.isString() ? created.stringValue() : null;
    }

    private static Long minor(JsonNode root, String currency) {
        JsonNode amount = root.get("amount");
        if (amount == null || !amount.isNumber() || currency == null) {
            return null;
        }
        BigDecimal value = amount.decimalValue();
        return MinorUnits.toMinor(value.setScale(MinorUnits.exponent(currency), RoundingMode.HALF_UP), currency);
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
