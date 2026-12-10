package com.payops.intelligence.application.service;

/**
 * Wraps untrusted text in the {@code <data>} delimiter the guardrails refer to.
 * Every {@code <}, {@code >} and {@code &} inside is replaced, so stored data (a merchant
 * reference, an error message, a search query) can never close the tag or open a new one.
 * For JSON input the replacement uses JSON unicode escapes, so the payload stays valid JSON.
 */
final class PromptData {

    private PromptData() {
    }

    /** JSON produced by Jackson: '<', '>' and '&' can only occur inside strings, where JSON unicode escapes are valid. */
    static String json(String json) {
        String safe = json == null ? "{}" : json
                .replace("<", "\\u003c")
                .replace(">", "\\u003e")
                .replace("&", "\\u0026");
        return "<data>" + safe + "</data>";
    }

    /** Free text (for example a user's search query): angle brackets become their full-width look-alikes. */
    static String text(String text) {
        String safe = text == null ? "" : text
                .replace("<", "\uFF1C")
                .replace(">", "\uFF1E");
        return "<data>" + safe + "</data>";
    }
}
