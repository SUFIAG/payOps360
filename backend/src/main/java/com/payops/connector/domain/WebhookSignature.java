package com.payops.connector.domain;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Webhook signature checks of the supported providers. Comparisons are constant-time and a
 * malformed header is simply invalid; the reason is never echoed to the caller.
 */
public final class WebhookSignature {

    /** Stripe's recommended replay window. */
    public static final long STRIPE_TOLERANCE_SECONDS = 300;

    private WebhookSignature() {
    }

    public static boolean verify(ConnectorType type, String secret, byte[] body, String header, Instant now) {
        return switch (type) {
            case STRIPE -> verifyStripe(secret, body, header, now);
            case CHECKOUT -> verifyCheckout(secret, body, header);
            case TAP -> verifyTap(secret, body, header);
        };
    }

    /**
     * Stripe-Signature: {@code t=<unix seconds>,v1=<hex>[,v1=<hex>...]}. The signed payload is
     * {@code t + "." + body}. Several v1 values appear while a secret is being rolled.
     */
    public static boolean verifyStripe(String secret, byte[] body, String header, Instant now) {
        if (secret == null || header == null || body == null) {
            return false;
        }
        Long timestamp = null;
        java.util.List<String> signatures = new java.util.ArrayList<>();
        for (String part : header.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (key.equals("t")) {
                try {
                    timestamp = Long.parseLong(value);
                } catch (NumberFormatException e) {
                    return false;
                }
            } else if (key.equals("v1")) {
                signatures.add(value);
            }
        }
        if (timestamp == null || signatures.isEmpty()
                || Math.abs(now.getEpochSecond() - timestamp) > STRIPE_TOLERANCE_SECONDS) {
            return false;
        }
        byte[] prefix = (timestamp + ".").getBytes(StandardCharsets.UTF_8);
        byte[] signed = new byte[prefix.length + body.length];
        System.arraycopy(prefix, 0, signed, 0, prefix.length);
        System.arraycopy(body, 0, signed, prefix.length, body.length);
        byte[] expected = hmac(secret, signed);
        boolean match = false;
        for (String candidate : signatures) {
            // Check every candidate so timing does not reveal which one matched.
            match |= constantTimeHexEquals(expected, candidate);
        }
        return match;
    }

    /** Cko-Signature: hex HMAC-SHA256 of the raw body with the webhook secret. */
    public static boolean verifyCheckout(String secret, byte[] body, String header) {
        if (secret == null || header == null || body == null) {
            return false;
        }
        return constantTimeHexEquals(hmac(secret, body), header.trim());
    }

    /**
     * Tap {@code hashstring}: hex HMAC-SHA256, with the account's secret key, of the canonical string
     * {@code x_id<id>x_amount<amount>x_currency<cur>x_gateway_reference<ref>x_payment_reference<ref>x_status<status>x_created<created>}
     * built from the event by the parser ({@code body} here is that canonical string, not the raw JSON).
     */
    public static boolean verifyTap(String secret, byte[] canonical, String header) {
        if (secret == null || header == null || canonical == null || canonical.length == 0) {
            return false;
        }
        return constantTimeHexEquals(hmac(secret, canonical), header.trim());
    }

    public static String hmacHex(String secret, byte[] data) {
        return HexFormat.of().formatHex(hmac(secret, data));
    }

    public static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static boolean constantTimeHexEquals(byte[] expected, String candidateHex) {
        byte[] candidate;
        try {
            candidate = HexFormat.of().parseHex(candidateHex.toLowerCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return false;
        }
        return MessageDigest.isEqual(expected, candidate);
    }

    private static byte[] hmac(String secret, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }
}
