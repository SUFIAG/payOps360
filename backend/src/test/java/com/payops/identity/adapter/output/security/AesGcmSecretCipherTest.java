package com.payops.identity.adapter.output.security;

import com.payops.identity.adapter.config.SecurityProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Duration;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AesGcmSecretCipherTest {

    private static final String DEV_KEY = "ZGV2LW9ubHktYWVzMjU2LWtleS1wYXlvcHMzNjAtISE=";
    private static final String REAL_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void developmentKeyIsRefusedOutsideDev() {
        assertThatThrownBy(() -> new AesGcmSecretCipher(properties(DEV_KEY), env("prod")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("development");
        assertThat(new AesGcmSecretCipher(properties(DEV_KEY), env("dev"))).isNotNull();
    }

    @Test
    void roundTripsWithARealKey() {
        AesGcmSecretCipher cipher = new AesGcmSecretCipher(properties(REAL_KEY), env("prod"));
        String encrypted = cipher.encrypt("JBSWY3DPEHPK3PXP");
        assertThat(encrypted).startsWith("v1:").doesNotContain("JBSWY3DPEHPK3PXP");
        assertThat(cipher.decrypt(encrypted)).isEqualTo("JBSWY3DPEHPK3PXP");
    }

    private static MockEnvironment env(String profile) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profile);
        return env;
    }

    private static SecurityProperties properties(String dataKey) {
        return new SecurityProperties(
                new SecurityProperties.Jwt("unused", "payops360", Duration.ofMinutes(15), Duration.ofMinutes(5)),
                Duration.ofHours(12), dataKey, true, List.of("http://localhost:3000"),
                new SecurityProperties.Lockout(5, Duration.ofMinutes(15), 30),
                new SecurityProperties.RateLimit(10, 600),
                new SecurityProperties.Password(12, 5, 90));
    }
}
