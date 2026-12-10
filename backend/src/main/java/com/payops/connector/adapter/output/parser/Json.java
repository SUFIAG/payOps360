package com.payops.connector.adapter.output.parser;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/** Null-safe readers over a Jackson tree. */
final class Json {

    private Json() {
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull() || value.isMissingNode() || value.isObject() || value.isArray()) {
            return null;
        }
        String text = value.asString();
        return text == null || text.isBlank() ? null : text;
    }

    static String text(JsonNode node, String field, int maxLength) {
        String value = text(node, field);
        return value == null || value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    static Long number(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || !value.isNumber() || !value.canConvertToLong()) {
            return null;
        }
        return value.longValue();
    }

    static JsonNode object(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isObject() ? value : null;
    }

    static Instant epochSeconds(JsonNode node, String field) {
        Long seconds = number(node, field);
        return seconds == null ? null : Instant.ofEpochSecond(seconds);
    }

    static Instant isoInstant(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static String country(String value) {
        return value != null && value.matches("[A-Za-z]{2}") ? value.toUpperCase() : null;
    }

    static String currency(String value) {
        return value != null && value.matches("[A-Za-z]{3}") ? value.toUpperCase() : null;
    }
}
