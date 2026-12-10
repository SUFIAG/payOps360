package com.payops.shared.adapter.persistence;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * One-shot schema migration, run as its own ECS task before each API rollout
 * ({@code java ... JarLauncher migrate}). It is the only process that holds the schema
 * owner's credentials: the API itself starts with Flyway disabled and connects as the
 * least-privilege runtime login.
 * <p>
 * It starts no Spring context (no web server, schedulers or simulator): Flyway applies
 * {@code classpath:db/migration}, then {@link AppRoleProvisioner} creates or updates the
 * runtime login. Exit code 0 means the schema is current.
 * <p>
 * Environment: {@code DB_URL}; {@code SPRING_FLYWAY_USER} and {@code SPRING_FLYWAY_PASSWORD}
 * (schema owner); {@code DB_USERNAME} and {@code DB_PASSWORD} (runtime login to provision).
 */
public final class DatabaseMigration {

    private static final Logger log = LoggerFactory.getLogger(DatabaseMigration.class);
    static final String LOCATION = "classpath:db/migration";

    private DatabaseMigration() {
    }

    /** @return the process exit code */
    public static int run(Map<String, String> env) {
        String url = env.getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/payops360");
        String owner = required(env, "SPRING_FLYWAY_USER");
        String ownerPassword = required(env, "SPRING_FLYWAY_PASSWORD");
        String runtimeLogin = required(env, "DB_USERNAME");
        String runtimePassword = required(env, "DB_PASSWORD");
        if (owner.equals(runtimeLogin)) {
            throw new IllegalStateException("DB_USERNAME must be the runtime login, not the schema owner");
        }
        try {
            MigrateResult result = Flyway.configure()
                    .dataSource(url, owner, ownerPassword)
                    .locations(LOCATION)
                    .callbacks(new AppRoleProvisioner(runtimeLogin, runtimePassword))
                    .load()
                    .migrate();
            log.info("Schema migrated from {} to {} ({} migration(s) applied)",
                    result.initialSchemaVersion, result.targetSchemaVersion, result.migrationsExecuted);
            return 0;
        } catch (RuntimeException e) {
            log.error("Schema migration failed", e);
            return 1;
        }
    }

    private static String required(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " must be set for the migration task");
        }
        return value;
    }
}
