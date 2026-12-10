package com.payops.shared.adapter.persistence;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * When the API runs with Flyway disabled (AWS: migrations run in a separate task before each
 * rollout, see {@link DatabaseMigration}), refuses to start against a database that is older
 * than the code. A newer database is fine: during a rollout or a rollback, older tasks keep
 * running against an expanded schema (migrations are backward compatible by rule).
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "spring.flyway.enabled", havingValue = "false")
class SchemaVersionGuard {

    private static final Pattern VERSIONED = Pattern.compile("^V([0-9][0-9._]*)__.+\\.sql$");

    SchemaVersionGuard(JdbcTemplate jdbc) {
        MigrationVersion expected = latestPackagedVersion();
        String installed = jdbc.queryForObject("SELECT payops_schema_version()", String.class);
        check(expected, installed);
        log.info("Database schema version {} (code expects at least {})", installed, expected);
    }

    static void check(MigrationVersion expected, String installed) {
        if (installed == null || MigrationVersion.fromVersion(installed).compareTo(expected) < 0) {
            throw new IllegalStateException("Database schema is at version " + installed + " but this release needs "
                    + expected + ". Run the migration task first (DatabaseMigration).");
        }
    }

    static MigrationVersion latestPackagedVersion() {
        try {
            Resource[] scripts = new PathMatchingResourcePatternResolver()
                    .getResources(DatabaseMigration.LOCATION + "/V*__*.sql");
            return Arrays.stream(scripts)
                    .map(Resource::getFilename)
                    .filter(Objects::nonNull)
                    .map(VERSIONED::matcher)
                    .filter(Matcher::matches)
                    .map(m -> MigrationVersion.fromVersion(m.group(1)))
                    .max(MigrationVersion::compareTo)
                    .orElseThrow(() -> new IllegalStateException("No migrations packaged"));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot list packaged migrations", e);
        }
    }
}
