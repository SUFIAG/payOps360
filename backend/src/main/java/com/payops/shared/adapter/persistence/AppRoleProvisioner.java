package com.payops.shared.adapter.persistence;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * After migrations, makes sure the API's own database login exists, has the configured
 * password and belongs to the least-privilege {@code payops_app} role (migration V9).
 * <p>
 * Runs only when migrations use a different account than the API, i.e. when
 * {@code SPRING_FLYWAY_USER} / {@code SPRING_FLYWAY_PASSWORD} name the schema owner and
 * {@code DB_USERNAME} / {@code DB_PASSWORD} name the runtime login. With one shared account
 * (local development) it does nothing, and row-level security is not enforced because the
 * owner is exempt from it. The password travels as a bound parameter, never inside SQL text.
 */
@Slf4j
@Component
class AppRoleProvisioner implements Callback {

    private static final String PROVISION = """
            DO $$
            DECLARE
                login TEXT := current_setting('payops.provision_login');
                secret TEXT := current_setting('payops.provision_secret');
            BEGIN
                IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = login) THEN
                    EXECUTE format('CREATE ROLE %I LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS',
                                   login, secret);
                ELSE
                    EXECUTE format('ALTER ROLE %I LOGIN PASSWORD %L', login, secret);
                END IF;
                EXECUTE format('GRANT payops_app TO %I', login);
            END;
            $$""";

    private final String login;
    private final String password;

    AppRoleProvisioner(@Value("${spring.datasource.username:}") String login,
                       @Value("${spring.datasource.password:}") String password) {
        this.login = login;
        this.password = password;
    }

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.AFTER_MIGRATE;
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return true;
    }

    @Override
    public void handle(Event event, Context context) {
        if (login.isBlank() || password.isBlank()) {
            return;
        }
        try {
            Connection connection = context.getConnection();
            if (login.equals(currentUser(connection))) {
                return;
            }
            if (isPrivileged(connection, login)) {
                log.warn("Database login {} is a superuser or bypasses RLS; row-level security is not enforced", login);
                return;
            }
            try (PreparedStatement set = connection.prepareStatement(
                    "SELECT set_config('payops.provision_login', ?, true), set_config('payops.provision_secret', ?, true)")) {
                set.setString(1, login);
                set.setString(2, password);
                set.execute();
            }
            try (Statement provision = connection.createStatement()) {
                provision.execute(PROVISION);
                provision.execute("SELECT set_config('payops.provision_secret', '', true)");
            }
            log.info("Database login {} is provisioned in role payops_app", login);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not provision the application database login " + login, e);
        }
    }

    @Override
    public String getCallbackName() {
        return "payops-app-role";
    }

    private static String currentUser(Connection connection) throws SQLException {
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT current_user")) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static boolean isPrivileged(Connection connection, String role) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname = ?")) {
            s.setString(1, role);
            try (ResultSet rs = s.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }
}
