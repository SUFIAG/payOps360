package com.payops.identity.adapter.output.persistence;

import com.payops.identity.application.port.output.SsoLoginStateRepository;
import com.payops.identity.domain.SsoLoginState;
import com.payops.identity.domain.SsoProtocol;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcSsoLoginStateRepository implements SsoLoginStateRepository {

    private static final String RETURNING = " RETURNING id, organization_id, state_hash, browser_hash, nonce, "
            + "code_verifier_enc, expires_at, created_at, protocol, saml_request_id";

    private static final RowMapper<SsoLoginState> MAPPER = (rs, i) -> new SsoLoginState(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getString("state_hash"), rs.getString("browser_hash"),
            rs.getString("nonce"), rs.getString("code_verifier_enc"), rs.getTimestamp("expires_at").toInstant(),
            rs.getTimestamp("created_at").toInstant(), SsoProtocol.valueOf(rs.getString("protocol")),
            rs.getString("saml_request_id"));

    private final JdbcTemplate jdbc;

    @Override
    public void save(SsoLoginState s) {
        jdbc.update("INSERT INTO sso_login_states (organization_id, state_hash, browser_hash, nonce, "
                        + "code_verifier_enc, expires_at, created_at, protocol, saml_request_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                s.organizationId(), s.stateHash(), s.browserHash(), s.nonce(), s.codeVerifierEncrypted(),
                Timestamp.from(s.expiresAt()), Timestamp.from(s.createdAt()), s.protocol().name(), s.samlRequestId());
    }

    @Override
    public Optional<SsoLoginState> consume(String stateHash, Instant now) {
        return jdbc.query("UPDATE sso_login_states SET consumed_at = ? WHERE state_hash = ? AND consumed_at IS NULL "
                        + "AND expires_at > ? AND protocol = 'OIDC'" + RETURNING, MAPPER,
                Timestamp.from(now), stateHash, Timestamp.from(now)).stream().findFirst();
    }

    @Override
    public Optional<SsoLoginState> consumeSaml(String requestId, String stateHash, Instant now) {
        return jdbc.query("UPDATE sso_login_states SET consumed_at = ? WHERE saml_request_id = ? AND state_hash = ? "
                        + "AND consumed_at IS NULL AND expires_at > ? AND protocol = 'SAML'" + RETURNING, MAPPER,
                Timestamp.from(now), requestId, stateHash, Timestamp.from(now)).stream().findFirst();
    }

    @Override
    public void attachHandoff(long stateId, String handoffHash, String email, String name, Instant expiresAt) {
        jdbc.update("UPDATE sso_login_states SET handoff_hash = ?, federated_email = ?, federated_name = ?, "
                + "handoff_expires_at = ? WHERE id = ?", handoffHash, email, name, Timestamp.from(expiresAt), stateId);
    }

    @Override
    public Optional<SsoLoginState.SamlHandoff> consumeHandoff(String handoffHash, Instant now) {
        return jdbc.query("UPDATE sso_login_states SET handoff_consumed_at = ? WHERE handoff_hash = ? "
                        + "AND handoff_consumed_at IS NULL AND handoff_expires_at > ? "
                        + "RETURNING id, organization_id, browser_hash, federated_email, federated_name",
                (rs, i) -> new SsoLoginState.SamlHandoff(rs.getLong("id"), rs.getLong("organization_id"),
                        rs.getString("browser_hash"), rs.getString("federated_email"), rs.getString("federated_name")),
                Timestamp.from(now), handoffHash, Timestamp.from(now)).stream().findFirst();
    }

    @Override
    public int deleteExpired(Instant before) {
        return jdbc.update("DELETE FROM sso_login_states WHERE expires_at < ?", Timestamp.from(before));
    }
}
