package com.payops.bootstrap;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProfileGuardTest {

    @Test
    void refusesToStartWithoutAnExplicitProfile() {
        assertThatThrownBy(() -> ProfileGuard.check(new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("SPRING_PROFILES_ACTIVE");
    }

    @Test
    void refusesDevAndProdTogether() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod", "dev");
        assertThatThrownBy(() -> ProfileGuard.check(env)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void acceptsASingleExplicitProfile() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        MockEnvironment dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        assertThatCode(() -> ProfileGuard.check(prod)).doesNotThrowAnyException();
        assertThatCode(() -> ProfileGuard.check(dev)).doesNotThrowAnyException();
    }
}
