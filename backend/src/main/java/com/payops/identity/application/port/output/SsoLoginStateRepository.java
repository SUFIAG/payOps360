package com.payops.identity.application.port.output;

import com.payops.identity.domain.SsoLoginState;

import java.time.Instant;
import java.util.Optional;

public interface SsoLoginStateRepository {

    void save(SsoLoginState state);

    /** Atomically marks the unexpired, unused state as used and returns it; empty otherwise. */
    Optional<SsoLoginState> consume(String stateHash, Instant now);

    /**
     * Atomically marks the unexpired, unused SAML attempt with this AuthnRequest ID and RelayState
     * hash as used and returns it; empty otherwise.
     */
    Optional<SsoLoginState> consumeSaml(String requestId, String stateHash, Instant now);

    /** Stores the verified identity of a consumed SAML attempt under a one-time hand-off code hash. */
    void attachHandoff(long stateId, String handoffHash, String email, String name, Instant expiresAt);

    /** Atomically redeems an unexpired, unused hand-off code; empty otherwise. */
    Optional<SsoLoginState.SamlHandoff> consumeHandoff(String handoffHash, Instant now);

    int deleteExpired(Instant before);
}
