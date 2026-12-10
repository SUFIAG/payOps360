package com.payops.kyc.domain;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Optional;

/**
 * Sumsub's native webhook format. Sumsub signs the raw body with the webhook secret key and sends
 * {@code X-Payload-Digest: <hex HMAC>} plus {@code X-Payload-Digest-Alg: HMAC_SHA256_HEX} (or SHA1 / SHA512).
 * The secret is the one this endpoint generates; paste it as the webhook secret key in the Sumsub dashboard.
 *
 * <p>Sumsub signs no timestamp, so replays are stopped by the per-organisation event dedupe key
 * (applicant + event type + creation time), and events older than {@link #MAX_AGE_DAYS} are refused.
 */
public final class SumsubWebhook {

    public static final String DIGEST_HEADER = "X-Payload-Digest";
    public static final String ALG_HEADER = "X-Payload-Digest-Alg";
    public static final String PROVIDER = "sumsub";
    public static final long MAX_AGE_DAYS = 7;

    private SumsubWebhook() {
    }

    /** Java MAC name for a Sumsub algorithm header; empty when unknown. A missing header means SHA-256. */
    static Optional<String> macAlgorithm(String alg) {
        if (alg == null || alg.isBlank()) {
            return Optional.of("HmacSHA256");
        }
        return switch (alg.trim().toUpperCase(Locale.ROOT)) {
            case "HMAC_SHA256_HEX" -> Optional.of("HmacSHA256");
            case "HMAC_SHA512_HEX" -> Optional.of("HmacSHA512");
            case "HMAC_SHA1_HEX" -> Optional.of("HmacSHA1");
            default -> Optional.empty();
        };
    }

    public static String sign(String secret, String alg, byte[] body) {
        return hmacHex(secret, macAlgorithm(alg).orElseThrow(), body);
    }

    public static boolean verify(String secret, String digest, String alg, byte[] body) {
        if (secret == null || digest == null || body == null) {
            return false;
        }
        Optional<String> mac = macAlgorithm(alg);
        if (mac.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(hmacHex(secret, mac.get(), body).getBytes(StandardCharsets.US_ASCII),
                digest.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII));
    }

    /**
     * Maps a Sumsub event to a PayOps verdict (VERIFIED, REJECTED or PENDING). Empty means the event
     * carries no verdict (for example applicantCreated) and is ignored.
     *
     * <ul>
     *   <li>applicantReviewed + GREEN: VERIFIED</li>
     *   <li>applicantReviewed + RED + FINAL: REJECTED</li>
     *   <li>applicantReviewed + RED + RETRY (customer may resubmit): PENDING</li>
     *   <li>applicantPending, applicantOnHold, applicantReset, applicantPersonalInfoChanged: PENDING</li>
     * </ul>
     */
    public static Optional<String> verdict(String type, String reviewAnswer, String rejectType) {
        if (type == null) {
            return Optional.empty();
        }
        return switch (type) {
            case "applicantReviewed" -> {
                String answer = reviewAnswer == null ? "" : reviewAnswer.toUpperCase(Locale.ROOT);
                if (answer.equals("GREEN")) {
                    yield Optional.of("VERIFIED");
                }
                if (answer.equals("RED")) {
                    yield Optional.of("RETRY".equalsIgnoreCase(rejectType) ? "PENDING" : "REJECTED");
                }
                yield Optional.empty();
            }
            case "applicantPending", "applicantOnHold", "applicantReset", "applicantPersonalInfoChanged" ->
                    Optional.of("PENDING");
            default -> Optional.empty();
        };
    }

    /** Dedupe key for one Sumsub delivery, at most 120 characters. */
    public static String eventKey(String applicantId, String type, String createdAt) {
        String key = "sumsub:" + applicantId + ":" + type + ":" + (createdAt == null ? "" : createdAt);
        return key.length() > 120 ? key.substring(0, 120) : key;
    }

    private static String hmacHex(String secret, String algorithm, byte[] body) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), algorithm));
            return java.util.HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(algorithm + " unavailable", e);
        }
    }
}
