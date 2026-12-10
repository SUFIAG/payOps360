package com.payops.identity.adapter.output.persistence;

import com.payops.identity.application.port.output.ApiKeyRepository;
import com.payops.identity.domain.ApiKey;
import com.payops.identity.domain.Permission;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
@RequiredArgsConstructor
class JdbcApiKeyRepository implements ApiKeyRepository {

    private static final String COLUMNS = "id, public_id, organization_id, name, key_prefix, scopes, created_by, "
            + "created_at, expires_at, last_used_at, revoked_at";
    private static final RowMapper<ApiKey> MAPPER = (rs, i) -> new ApiKey(rs.getLong("id"),
            rs.getObject("public_id", UUID.class), rs.getLong("organization_id"), rs.getString("name"),
            rs.getString("key_prefix"), scopes(rs.getArray("scopes")), rs.getLong("created_by"),
            instant(rs, "created_at"), instant(rs, "expires_at"), instant(rs, "last_used_at"),
            instant(rs, "revoked_at"));

    private final JdbcTemplate jdbc;

    @Override
    public ApiKey create(ApiKey key, String keyHash) {
        Long id = jdbc.queryForObject("INSERT INTO api_keys (public_id, organization_id, name, key_prefix, key_sha256, "
                        + "scopes, created_by, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?::text[], ?, ?, ?) "
                        + "RETURNING id", Long.class, key.publicId(), key.organizationId(), key.name(), key.keyPrefix(),
                keyHash, "{" + String.join(",", key.scopes().stream().map(Enum::name).sorted().toList()) + "}",
                key.createdBy(), Timestamp.from(key.createdAt()), ts(key.expiresAt()));
        return new ApiKey(id, key.publicId(), key.organizationId(), key.name(), key.keyPrefix(), key.scopes(),
                key.createdBy(), key.createdAt(), key.expiresAt(), null, null);
    }

    @Override
    public List<ApiKey> findAll(long organizationId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM api_keys WHERE organization_id = ? "
                + "ORDER BY revoked_at IS NOT NULL, created_at DESC", MAPPER, organizationId);
    }

    @Override
    public Optional<ApiKey> findByPublicId(long organizationId, UUID publicId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM api_keys WHERE organization_id = ? AND public_id = ?", MAPPER,
                organizationId, publicId).stream().findFirst();
    }

    @Override
    public Optional<ApiKey> findByHash(String keyHash) {
        return jdbc.query("SELECT " + COLUMNS + " FROM api_keys WHERE key_sha256 = ?", MAPPER, keyHash)
                .stream().findFirst();
    }

    @Override
    public long countActive(long organizationId, Instant now) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM api_keys WHERE organization_id = ? AND revoked_at IS NULL "
                + "AND (expires_at IS NULL OR expires_at > ?)", Long.class, organizationId, Timestamp.from(now));
        return n == null ? 0 : n;
    }

    @Override
    public void revoke(long id, Instant now) {
        jdbc.update("UPDATE api_keys SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL", Timestamp.from(now), id);
    }

    @Override
    public void touch(long id, Instant now) {
        jdbc.update("UPDATE api_keys SET last_used_at = ? WHERE id = ?", Timestamp.from(now), id);
    }

    private static Set<Permission> scopes(Array array) throws SQLException {
        Set<Permission> result = EnumSet.noneOf(Permission.class);
        if (array != null) {
            for (Object o : (Object[]) array.getArray()) {
                try {
                    result.add(Permission.valueOf((String) o));
                } catch (IllegalArgumentException ignored) {
                    // A permission removed from the catalogue simply stops being granted.
                }
            }
        }
        return result;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }
}
