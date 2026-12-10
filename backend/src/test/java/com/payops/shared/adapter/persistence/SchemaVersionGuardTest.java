package com.payops.shared.adapter.persistence;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchemaVersionGuardTest {

    @Test
    void latestPackagedVersionIsTheHighestScript() {
        assertThat(SchemaVersionGuard.latestPackagedVersion()).isEqualTo(MigrationVersion.fromVersion("31"));
    }

    @Test
    void currentOrNewerDatabaseIsAccepted() {
        MigrationVersion expected = MigrationVersion.fromVersion("23");
        assertThatCode(() -> SchemaVersionGuard.check(expected, "23")).doesNotThrowAnyException();
        // A rollback runs older code against an expanded schema.
        assertThatCode(() -> SchemaVersionGuard.check(expected, "24")).doesNotThrowAnyException();
    }

    @Test
    void olderOrEmptyDatabaseIsRefused() {
        MigrationVersion expected = MigrationVersion.fromVersion("23");
        assertThatThrownBy(() -> SchemaVersionGuard.check(expected, "9"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("migration task");
        assertThatThrownBy(() -> SchemaVersionGuard.check(expected, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void migrationNeedsSeparateOwnerAndRuntimeCredentials() {
        assertThatThrownBy(() -> DatabaseMigration.run(Map.of("DB_USERNAME", "app", "DB_PASSWORD", "x")))
                .hasMessageContaining("SPRING_FLYWAY_USER");
        assertThatThrownBy(() -> DatabaseMigration.run(Map.of("SPRING_FLYWAY_USER", "owner",
                "SPRING_FLYWAY_PASSWORD", "x", "DB_USERNAME", "owner", "DB_PASSWORD", "x")))
                .hasMessageContaining("runtime login");
    }
}
