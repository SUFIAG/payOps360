package com.payops.identity.application.port.input;

import java.util.Optional;

/** Resolves a SCIM bearer token (system scope; called by the SCIM security filter). */
public interface ScimTokenAuthenticationUseCase {

    Optional<ScimClient> authenticate(String rawToken);

    record ScimClient(long tokenId, long organizationId) {
    }
}
