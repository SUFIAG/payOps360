package com.payops.identity.application.service;

import com.payops.identity.application.port.output.ActionTokenRepository;
import com.payops.identity.domain.ActionToken;
import com.payops.identity.domain.InvalidTokenException;
import com.payops.identity.domain.TokenPurpose;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * Issues and redeems single-use e-mail tokens: 32 random bytes (256 bits),
 * URL-safe Base64 encoded; only the SHA-256 hash is persisted. Issuing a new
 * token supersedes any outstanding token of the same purpose.
 */
@Component
@RequiredArgsConstructor
public class OneTimeTokens {

    private static final int TOKEN_BYTES = 32;
    /** Rejects absurd input before hashing; real tokens are 43 characters. */
    private static final int MAX_TOKEN_LENGTH = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ActionTokenRepository repository;
    private final Clock clock;

    /** @return the raw token; it is never stored and must only be placed in the e-mail link */
    public String issue(long userId, TokenPurpose purpose) {
        Instant now = clock.instant();
        repository.invalidateOutstanding(userId, purpose, now);
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repository.save(ActionToken.issue(userId, purpose, raw, now));
        return raw;
    }

    private static final char[] CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789".toCharArray();

    /** Issues a short code (XXXX-XXXX, about 40 bits) for the user to type; same storage and single use as links. */
    public String issueCode(long userId, TokenPurpose purpose) {
        Instant now = clock.instant();
        repository.invalidateOutstanding(userId, purpose, now);
        StringBuilder code = new StringBuilder(9);
        for (int i = 0; i < 8; i++) {
            if (i == 4) {
                code.append('-');
            }
            code.append(CODE_ALPHABET[RANDOM.nextInt(CODE_ALPHABET.length)]);
        }
        String raw = code.toString();
        repository.save(ActionToken.issue(userId, purpose, normalizeCode(raw), now));
        return raw;
    }

    /** Resolves a typed code for one user; anything else is rejected like an unknown token. */
    public ActionToken resolveCode(long userId, String typed, TokenPurpose purpose) {
        if (typed == null || typed.isBlank() || typed.length() > 20) {
            throw new InvalidTokenException();
        }
        ActionToken token = resolve(normalizeCode(typed), purpose);
        if (token.userId() != userId) {
            throw new InvalidTokenException();
        }
        return token;
    }

    public java.util.Optional<Instant> lastConsumedAt(long userId, java.util.Collection<TokenPurpose> purposes) {
        return repository.lastConsumedAt(userId, purposes);
    }

    private static String normalizeCode(String code) {
        return code.replace("-", "").replace(" ", "").trim().toUpperCase(java.util.Locale.ROOT);
    }

    /** Looks a token up without using it. Unknown, expired, used or wrong-purpose tokens are rejected alike. */
    public ActionToken resolve(String rawToken, TokenPurpose purpose) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > MAX_TOKEN_LENGTH) {
            throw new InvalidTokenException();
        }
        return repository.findByHash(ActionToken.hash(rawToken.trim()))
                .filter(t -> t.purpose() == purpose)
                .filter(t -> t.isUsable(clock.instant()))
                .orElseThrow(InvalidTokenException::new);
    }

    /** Marks the token used; fails if a concurrent request redeemed it first. */
    public void consume(ActionToken token) {
        if (token.id() == null || !repository.markConsumed(token.id(), clock.instant())) {
            throw new InvalidTokenException();
        }
    }

    /** Throttle for "send me another link" requests. */
    public boolean issuedWithin(long userId, TokenPurpose purpose, Duration window) {
        Instant threshold = clock.instant().minus(window);
        return repository.lastIssuedAt(userId, purpose).map(t -> t.isAfter(threshold)).orElse(false);
    }

    public void revokeAll(long userId, TokenPurpose purpose) {
        repository.invalidateOutstanding(userId, purpose, clock.instant());
    }
}
