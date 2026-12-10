package com.payops.shared.adapter.persistence;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Stamps every pooled connection, as it is handed out, with the thread's {@link TenantScope}:
 * {@code payops.org_id} and {@code payops.bypass_rls}. Both are always written, so a value
 * left by the previous borrower never leaks into the next one.
 */
public class TenantAwareDataSource extends DelegatingDataSource {

    private static final String STAMP =
            "SELECT set_config('payops.org_id', ?, false), set_config('payops.bypass_rls', ?, false)";

    public TenantAwareDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return stamp(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return stamp(super.getConnection(username, password));
    }

    private static Connection stamp(Connection connection) throws SQLException {
        TenantScope.Scope scope = TenantScope.current();
        try (PreparedStatement statement = connection.prepareStatement(STAMP)) {
            statement.setString(1, scope.organizationId() == null ? "" : scope.organizationId().toString());
            statement.setString(2, scope.bypass() ? "on" : "off");
            statement.execute();
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return connection;
    }
}
