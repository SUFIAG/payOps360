package com.payops.identity.adapter.output.persistence;

import com.payops.identity.application.port.output.ScimDirectory;
import com.payops.identity.application.port.output.ScimTokenRepository;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.ScimToken;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SCIM tokens (hashes only), external-id links and the user queries SCIM paging needs.
 * The {@code users} table has no row-level security, so every user query names the organisation.
 */
@Component
@RequiredArgsConstructor
class JdbcScimRepository implements ScimTokenRepository, ScimDirectory {

    private static final RowMapper<ScimToken> TOKEN = (rs, i) -> new ScimToken(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("last_used_at") == null ? null : rs.getTimestamp("last_used_at").toInstant());

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ tokens

    @Override
    public int revokeActive(long organizationId, Instant now) {
        return jdbc.update("UPDATE scim_tokens SET revoked_at = ? WHERE organization_id = ? AND revoked_at IS NULL",
                Timestamp.from(now), organizationId);
    }

    @Override
    public ScimToken create(long organizationId, String tokenHash, Long createdBy, Instant now) {
        Long id = jdbc.queryForObject("INSERT INTO scim_tokens (organization_id, token_sha256, created_by, created_at) "
                + "VALUES (?, ?, ?, ?) RETURNING id", Long.class, organizationId, tokenHash, createdBy,
                Timestamp.from(now));
        return new ScimToken(id, organizationId, now, null);
    }

    @Override
    public Optional<ScimToken> findActiveByHash(String tokenHash) {
        return jdbc.query("SELECT id, organization_id, created_at, last_used_at FROM scim_tokens "
                + "WHERE token_sha256 = ? AND revoked_at IS NULL", TOKEN, tokenHash).stream().findFirst();
    }

    @Override
    public Optional<ScimToken> findActive(long organizationId) {
        return jdbc.query("SELECT id, organization_id, created_at, last_used_at FROM scim_tokens "
                + "WHERE organization_id = ? AND revoked_at IS NULL", TOKEN, organizationId).stream().findFirst();
    }

    @Override
    public void touch(long tokenId, Instant now) {
        jdbc.update("UPDATE scim_tokens SET last_used_at = ? WHERE id = ?", Timestamp.from(now), tokenId);
    }

    // --------------------------------------------------------------- directory

    @Override
    public List<Long> userIds(long organizationId, int offset, int limit) {
        return jdbc.queryForList("SELECT id FROM users WHERE organization_id = ? ORDER BY id OFFSET ? LIMIT ?",
                Long.class, organizationId, offset, limit);
    }

    @Override
    public long countUsers(long organizationId) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM users WHERE organization_id = ?", Long.class,
                organizationId);
        return count == null ? 0 : count;
    }

    @Override
    public List<Long> userIdsWithRole(long organizationId, Role role) {
        return jdbc.queryForList("SELECT id FROM users WHERE organization_id = ? AND role = ? ORDER BY id",
                Long.class, organizationId, role.name());
    }

    @Override
    public Optional<Long> userIdByExternalId(long organizationId, String externalId) {
        return jdbc.queryForList("SELECT user_id FROM scim_user_links WHERE organization_id = ? AND external_id = ?",
                Long.class, organizationId, externalId).stream().findFirst();
    }

    @Override
    public Optional<String> externalId(long userId) {
        return jdbc.queryForList("SELECT external_id FROM scim_user_links WHERE user_id = ?", String.class, userId)
                .stream().findFirst();
    }

    @Override
    public Map<Long, String> externalIds(List<Long> userIds) {
        Map<Long, String> result = new HashMap<>();
        if (userIds.isEmpty()) {
            return result;
        }
        jdbc.query("SELECT user_id, external_id FROM scim_user_links WHERE user_id = ANY (?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", userIds.toArray())),
                rs -> {
                    result.put(rs.getLong("user_id"), rs.getString("external_id"));
                });
        return result;
    }

    @Override
    public void linkExternalId(long organizationId, long userId, String externalId) {
        if (externalId == null) {
            jdbc.update("DELETE FROM scim_user_links WHERE user_id = ?", userId);
            return;
        }
        jdbc.update("INSERT INTO scim_user_links (user_id, organization_id, external_id, created_at) "
                + "VALUES (?, ?, ?, now()) ON CONFLICT (user_id) DO UPDATE SET external_id = EXCLUDED.external_id",
                userId, organizationId, externalId);
    }
}
