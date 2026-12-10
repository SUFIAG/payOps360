package com.payops.connector.adapter.output.persistence;

import com.payops.connector.application.port.output.ConnectionRepository;
import com.payops.connector.domain.ConnectorEnvironment;
import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.ProviderConnection;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
class JdbcConnectionRepository implements ConnectionRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<ProviderConnection> ROW = (rs, n) -> new ProviderConnection(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getLong("provider_id"),
            ConnectorType.valueOf(rs.getString("connector_type")), rs.getObject("endpoint_id", UUID.class),
            rs.getString("webhook_secret_enc"), rs.getString("api_key_enc"),
            ConnectorEnvironment.valueOf(rs.getString("environment")), rs.getBoolean("settle_on_capture"),
            rs.getBoolean("active"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    @Override
    public ProviderConnection insert(ProviderConnection c) {
        Long id = jdbc.queryForObject("""
                INSERT INTO provider_connections (organization_id, provider_id, connector_type, endpoint_id,
                                                  webhook_secret_enc, api_key_enc, environment, settle_on_capture,
                                                  active, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class, c.organizationId(), c.providerId(), c.type().name(), c.endpointId(),
                c.webhookSecretEncrypted(), c.apiKeyEncrypted(), c.environment().name(), c.settleOnCapture(),
                c.active(), Timestamp.from(c.createdAt()), Timestamp.from(c.updatedAt()));
        return findById(c.organizationId(), id).orElseThrow();
    }

    @Override
    public ProviderConnection update(ProviderConnection c) {
        jdbc.update("""
                UPDATE provider_connections SET webhook_secret_enc = ?, api_key_enc = ?, environment = ?,
                                                settle_on_capture = ?, active = ?, updated_at = ?
                WHERE organization_id = ? AND id = ?
                """, c.webhookSecretEncrypted(), c.apiKeyEncrypted(), c.environment().name(), c.settleOnCapture(),
                c.active(), Timestamp.from(c.updatedAt()), c.organizationId(), c.id());
        return findById(c.organizationId(), c.id()).orElseThrow();
    }

    @Override
    public Optional<ProviderConnection> findById(long organizationId, long id) {
        return jdbc.query("SELECT * FROM provider_connections WHERE organization_id = ? AND id = ?", ROW,
                organizationId, id).stream().findFirst();
    }

    @Override
    public Optional<ProviderConnection> findByEndpoint(UUID endpointId) {
        return jdbc.query("SELECT * FROM provider_connections WHERE endpoint_id = ?", ROW, endpointId)
                .stream().findFirst();
    }

    @Override
    public Optional<ProviderConnection> findByProvider(long organizationId, long providerId) {
        return jdbc.query("SELECT * FROM provider_connections WHERE organization_id = ? AND provider_id = ?", ROW,
                organizationId, providerId).stream().findFirst();
    }

    @Override
    public List<ProviderConnection> list(long organizationId) {
        return jdbc.query("SELECT * FROM provider_connections WHERE organization_id = ? ORDER BY id", ROW,
                organizationId);
    }
}
