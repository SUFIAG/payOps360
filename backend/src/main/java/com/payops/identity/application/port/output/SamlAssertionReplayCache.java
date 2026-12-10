package com.payops.identity.application.port.output;

import java.time.Instant;

/** Remembers accepted SAML assertion IDs until they expire, so each assertion is used once. */
public interface SamlAssertionReplayCache {

    /**
     * Records the assertion ID of the organisation.
     *
     * @return true the first time; false when the ID was already accepted and has not expired
     */
    boolean firstUse(long organizationId, String assertionId, Instant expiresAt, Instant now);
}
