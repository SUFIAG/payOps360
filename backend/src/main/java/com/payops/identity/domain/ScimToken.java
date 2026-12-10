package com.payops.identity.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Bearer token an identity provider uses for SCIM provisioning. Only the SHA-256 hash is stored.
 */
public record ScimToken(Long id, long organizationId, Instant createdAt, Instant lastUsedAt) {

    public static final String PREFIX = "pos_scim_";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** {@code pos_scim_} followed by 32 random bytes, URL-safe Base64. */
    public static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String rawToken) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
