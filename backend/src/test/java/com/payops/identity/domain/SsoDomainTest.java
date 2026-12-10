package com.payops.identity.domain;

import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SsoDomainTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    @Test
    void domainsAreNormalisedAndValidated() {
        assertThat(SsoConfiguration.normalizeDomains(List.of(" Acme.COM ", "@eu.acme.com", "acme.com")))
                .containsExactly("acme.com", "eu.acme.com");
        assertThatThrownBy(() -> SsoConfiguration.normalizeDomains(List.of("not a domain")))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> SsoConfiguration.normalizeDomains(List.of("gmail.com")))
                .hasMessageContaining("public mail domain");
        assertThatThrownBy(() -> SsoConfiguration.normalizeDomains(List.of())).isInstanceOf(DomainException.class);
    }

    @Test
    void issuerMustBeHttpsExceptLoopbackInDevelopment() {
        assertThat(SsoConfiguration.requireSecureUrl("https://login.acme.com/tenant/v2.0", false, "X"))
                .isEqualTo("https://login.acme.com/tenant/v2.0");
        assertThatThrownBy(() -> SsoConfiguration.requireSecureUrl("http://login.acme.com", true, "X"))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> SsoConfiguration.requireSecureUrl("http://localhost:8080", false, "X"))
                .isInstanceOf(DomainException.class);
        assertThat(SsoConfiguration.requireSecureUrl("http://localhost:8080", true, "X")).isNotBlank();
        assertThatThrownBy(() -> SsoConfiguration.requireSecureUrl("https://user:pw@acme.com", false, "X"))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void enforcementSparesAdminsOnly() {
        SsoConfiguration enforced = new SsoConfiguration(1, "https://idp", "c", "s", List.of("acme.com"), true, true,
                Role.ANALYST, true, NOW, null);
        assertThat(enforced.refusesPasswordSignIn(Role.ANALYST)).isTrue();
        assertThat(enforced.refusesPasswordSignIn(Role.ADMIN)).isFalse();
        assertThat(enforced.coversEmail("dana@ACME.com")).isTrue();
        assertThat(enforced.coversEmail("dana@sub.acme.com")).isFalse();
    }

    @Test
    void externallyProvisionedUsersHaveNoPasswordAndNoPasswordAgeRule() {
        User user = User.provisionExternal(1, "Dana@Acme.com", "Dana", Role.ANALYST, true, NOW);
        assertThat(user.signsInWithSsoOnly()).isTrue();
        assertThat(user.email()).isEqualTo("dana@acme.com");
        user.registerSuccessfulLogin("10.0.0.1", NOW.plus(Duration.ofDays(400)), Duration.ofDays(90));
        assertThat(user.mustChangePassword()).isFalse();
        assertThatThrownBy(() -> user.resetPassword("hash", NOW)).isInstanceOf(DomainException.class);
    }

    @Test
    void scimTokensCarryThePrefixAndHashDeterministically() {
        String token = ScimToken.generate();
        assertThat(token).startsWith("pos_scim_").hasSize("pos_scim_".length() + 43);
        assertThat(ScimToken.hash(token)).isEqualTo(ScimToken.hash(token)).hasSize(64);
    }
}
