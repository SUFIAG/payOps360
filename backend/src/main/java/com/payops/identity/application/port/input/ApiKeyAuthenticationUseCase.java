package com.payops.identity.application.port.input;

import java.util.List;
import java.util.Optional;

/** Resolves a raw API key (system scope; called by the API-key security filter). */
public interface ApiKeyAuthenticationUseCase {

    Optional<ApiClient> authenticate(String rawKey);

    /**
     * @param permissions the key's scopes that its creator still holds
     * @param displayName {@code api-key:<prefix>} for audit entries
     */
    record ApiClient(long keyId, long organizationId, long userId, String displayName, String role,
                     List<String> permissions) {
    }
}
