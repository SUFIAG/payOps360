package com.payops.identity.application.port.output;

import com.payops.identity.domain.ScimToken;

import java.time.Instant;
import java.util.Optional;

public interface ScimTokenRepository {

    /** Revokes the organisation's active token, if any; returns the number revoked. */
    int revokeActive(long organizationId, Instant now);

    ScimToken create(long organizationId, String tokenHash, Long createdBy, Instant now);

    /** System-scope lookup of an unrevoked token by hash. */
    Optional<ScimToken> findActiveByHash(String tokenHash);

    Optional<ScimToken> findActive(long organizationId);

    void touch(long tokenId, Instant now);
}
