package com.payops.identity.application.port.output;

import com.payops.identity.domain.ApiKey;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApiKeyRepository {

    ApiKey create(ApiKey key, String keyHash);

    List<ApiKey> findAll(long organizationId);

    Optional<ApiKey> findByPublicId(long organizationId, UUID publicId);

    /** System scope: the authentication filter runs before any tenant scope exists. */
    Optional<ApiKey> findByHash(String keyHash);

    long countActive(long organizationId, Instant now);

    void revoke(long id, Instant now);

    void touch(long id, Instant now);
}
