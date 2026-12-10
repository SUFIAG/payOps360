package com.payops.bootstrap;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.Arrays;
import java.util.List;

/**
 * Refuses to start unless a Spring profile is set explicitly. Without this guard a
 * deployment that forgets SPRING_PROFILES_ACTIVE would silently fall back to a profile
 * chosen by the code. The dev profile turns on published keys, a seeded admin and a
 * mailbox that shows every tenant's reset links, so the choice must always be deliberate.
 */
public final class ProfileGuard implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        check(event.getEnvironment());
    }

    static void check(ConfigurableEnvironment environment) {
        List<String> active = Arrays.asList(environment.getActiveProfiles());
        if (active.isEmpty()) {
            throw new IllegalStateException("No Spring profile is set. Set SPRING_PROFILES_ACTIVE=prod for a deployment, "
                    + "or start locally with -Dspring-boot.run.profiles=dev.");
        }
        if (active.contains("dev") && active.contains("prod")) {
            throw new IllegalStateException("The dev and prod profiles must not be active together");
        }
    }
}
