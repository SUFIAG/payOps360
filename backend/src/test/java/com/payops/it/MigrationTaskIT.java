package com.payops.it;

import com.payops.shared.adapter.persistence.DatabaseMigration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The separate migration task (DatabaseMigration) against a real database, and the
 * runtime role's view of the schema version that SchemaVersionGuard relies on.
 */
class MigrationTaskIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;
    @Value("${spring.datasource.url}")
    String url;
    @Value("${spring.flyway.user}")
    String owner;
    @Value("${spring.flyway.password}")
    String ownerPassword;

    @Test
    void migrationTaskIsIdempotentAndProvisionsTheRuntimeLogin() {
        int exit = DatabaseMigration.run(Map.of("DB_URL", url, "SPRING_FLYWAY_USER", owner,
                "SPRING_FLYWAY_PASSWORD", ownerPassword, "DB_USERNAME", APP_LOGIN, "DB_PASSWORD", APP_PASSWORD));
        assertThat(exit).isZero();
        // The runtime login still works with the same password and still has no owner rights.
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo(APP_LOGIN);
        assertThat(jdbc.queryForObject("SELECT pg_has_role(current_user, 'payops_app', 'member')", Boolean.class))
                .isTrue();
    }

    @Test
    void runtimeRoleSeesTheSchemaVersionButNotTheHistory() {
        assertThat(jdbc.queryForObject("SELECT payops_schema_version()", String.class)).isEqualTo("31");
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('flyway_schema_history', 'SELECT')", Boolean.class))
                .isFalse();
    }

    @Test
    void failedMigrationExitsNonZero() {
        int exit = DatabaseMigration.run(Map.of("DB_URL", url, "SPRING_FLYWAY_USER", owner,
                "SPRING_FLYWAY_PASSWORD", "wrong-" + ownerPassword, "DB_USERNAME", APP_LOGIN,
                "DB_PASSWORD", APP_PASSWORD));
        assertThat(exit).isEqualTo(1);
    }
}
