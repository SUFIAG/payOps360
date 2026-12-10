package com.payops.identity.adapter.output.persistence;

import com.payops.identity.application.port.output.SamlAssertionReplayCache;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;

/** Accepted SAML assertion IDs in PostgreSQL; the primary key makes the first use atomic across instances. */
@Component
@RequiredArgsConstructor
class JdbcSamlAssertionReplayCache implements SamlAssertionReplayCache {

    private final JdbcTemplate jdbc;

    @Override
    public boolean firstUse(long organizationId, String assertionId, Instant expiresAt, Instant now) {
        jdbc.update("DELETE FROM saml_assertion_ids WHERE expires_at < ?", Timestamp.from(now));
        return jdbc.update("INSERT INTO saml_assertion_ids (organization_id, assertion_id, expires_at) "
                        + "VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                organizationId, assertionId, Timestamp.from(expiresAt)) == 1;
    }
}
