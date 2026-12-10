package com.payops.identity.application.port.input;

import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Tenant administration of API keys. */
public interface ApiKeyUseCase {

    List<ApiKeyView> list(long organizationId);

    /** Creates a key; the raw key is in the result and is never shown again. */
    CreatedApiKey create(Actor actor, String name, List<String> scopes, Integer expiresInDays, RequestContext context);

    void revoke(Actor actor, UUID keyId, RequestContext context);

    List<String> grantableScopes();

    record ApiKeyView(UUID id, String name, String prefix, List<String> scopes, String createdBy, Instant createdAt,
                      Instant expiresAt, Instant lastUsedAt, Instant revokedAt, boolean active) {
    }

    record CreatedApiKey(ApiKeyView key, String secret) {
    }
}
