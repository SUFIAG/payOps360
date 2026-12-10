package com.payops.identity.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Server-to-server API key of a tenant. Only the SHA-256 hash is stored; the raw key is shown once.
 * A key acts as its creator, limited to its scopes. Approval (checker) permissions and anything that
 * manages users, security or keys can never be granted to a key: four-eyes steps stay with people.
 */
public record ApiKey(Long id, UUID publicId, long organizationId, String name, String keyPrefix,
                     Set<Permission> scopes, long createdBy, Instant createdAt, Instant expiresAt,
                     Instant lastUsedAt, Instant revokedAt) {

    public static final String PREFIX = "pok_";
    /** Characters of the raw key kept for display ({@code pok_} plus 8). */
    static final int DISPLAY_PREFIX_LENGTH = PREFIX.length() + 8;
    public static final int MAX_KEYS_PER_ORGANIZATION = 25;

    /** Scopes an API key may carry. */
    public static final Set<Permission> GRANTABLE = EnumSet.of(
            Permission.PAYMENT_READ, Permission.PAYMENT_WRITE,
            Permission.REFUND_REQUEST, Permission.DISPUTE_MANAGE,
            Permission.PAYOUT_REQUEST, Permission.SCHEDULE_MANAGE,
            Permission.RECON_READ, Permission.RECON_MANAGE,
            Permission.LEDGER_READ, Permission.ANALYTICS_READ,
            Permission.KYC_MANAGE, Permission.PROVIDER_READ);

    private static final SecureRandom RANDOM = new SecureRandom();

    /** {@code pok_} followed by 32 random bytes, URL-safe Base64. */
    public static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String displayPrefix(String rawKey) {
        return rawKey.substring(0, Math.min(DISPLAY_PREFIX_LENGTH, rawKey.length()));
    }

    public static String hash(String rawKey) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(rawKey.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Validates requested scopes; throws {@link IllegalArgumentException} with a readable reason. */
    public static Set<Permission> validateScopes(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one scope");
        }
        Set<Permission> scopes = EnumSet.noneOf(Permission.class);
        for (String s : requested) {
            Permission p;
            try {
                p = Permission.valueOf(s);
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new IllegalArgumentException("Unknown scope " + s);
            }
            if (!GRANTABLE.contains(p)) {
                throw new IllegalArgumentException("Scope " + s + " cannot be granted to an API key");
            }
            scopes.add(p);
        }
        return scopes;
    }

    public boolean usableAt(Instant now) {
        return revokedAt == null && (expiresAt == null || expiresAt.isAfter(now));
    }

    /** Effective permissions: the key's scopes that its creator's role still has. */
    public Set<Permission> effectivePermissions(Role creatorRole) {
        Set<Permission> effective = EnumSet.noneOf(Permission.class);
        effective.addAll(scopes);
        effective.retainAll(creatorRole.permissions());
        return effective;
    }
}
