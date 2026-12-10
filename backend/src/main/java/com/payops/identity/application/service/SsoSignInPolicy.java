package com.payops.identity.application.service;

import com.payops.identity.application.port.output.SsoConfigurationRepository;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Decides when password sign-in and password recovery must give way to single sign-on:
 * <ul>
 *     <li>accounts created by SSO just-in-time sign-in or SCIM have no password at all;</li>
 *     <li>an organisation that enforces SSO refuses passwords for everyone except users with the
 *         ADMIN role, who keep password sign-in as a break-glass path when the identity provider
 *         is down or misconfigured.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
class SsoSignInPolicy {

    static final String SSO_ONLY_ACCOUNT = "SSO_ONLY_ACCOUNT";
    static final String SSO_ENFORCED = "SSO_ENFORCED";

    private final SsoConfigurationRepository configurations;

    /** @return the reason password sign-in is refused for this user, or empty when it is allowed */
    Optional<String> passwordRefusal(User user) {
        if (user.signsInWithSsoOnly()) {
            return Optional.of(SSO_ONLY_ACCOUNT);
        }
        return configurations.find(user.organizationId())
                .filter(c -> c.refusesPasswordSignIn(user.role()))
                .map(c -> SSO_ENFORCED);
    }

    /**
     * For an address without an account: true when its domain belongs to an organisation that
     * enforces SSO, so unknown and existing non-admin addresses of that domain get the same answer.
     */
    boolean domainEnforcesSso(String email) {
        String domain = SsoConfiguration.domainOf(email);
        return !domain.isEmpty() && configurations.findActiveByDomain(domain).map(SsoConfiguration::enforced)
                .orElse(false);
    }
}
