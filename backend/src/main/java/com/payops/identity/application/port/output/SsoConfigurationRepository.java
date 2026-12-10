package com.payops.identity.application.port.output;

import com.payops.identity.domain.SsoConfiguration;

import java.util.Optional;

public interface SsoConfigurationRepository {

    Optional<SsoConfiguration> find(long organizationId);

    /** The active configuration whose domain list contains {@code domain}; runs in system scope at sign-in. */
    Optional<SsoConfiguration> findActiveByDomain(String domain);

    /**
     * Inserts or replaces the organisation's configuration and its domain claims. Throws
     * {@link com.payops.shared.domain.ConflictException} ({@code SSO_DOMAIN_TAKEN}) when another
     * organisation already claimed one of the domains.
     */
    SsoConfiguration save(SsoConfiguration configuration);
}
