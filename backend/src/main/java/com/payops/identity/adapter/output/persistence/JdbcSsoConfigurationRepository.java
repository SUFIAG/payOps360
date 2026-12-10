package com.payops.identity.adapter.output.persistence;

import com.payops.identity.application.port.output.SsoConfigurationRepository;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.SsoProtocol;
import com.payops.shared.domain.ConflictException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * SSO configurations. Domain uniqueness across organisations is enforced by the primary key of
 * {@code sso_domain_claims}, which PostgreSQL checks even for rows that row-level security hides.
 */
@Component
@RequiredArgsConstructor
class JdbcSsoConfigurationRepository implements SsoConfigurationRepository {

    private static final String COLUMNS = "organization_id, issuer, client_id, client_secret_enc, email_domains, "
            + "enforced, jit_provisioning, default_role, active, updated_at, updated_by, protocol, saml_idp_entity_id, "
            + "saml_sso_url, saml_idp_certificates";

    private static final RowMapper<SsoConfiguration> MAPPER = (rs, i) -> {
        Array domains = rs.getArray("email_domains");
        Array certificates = rs.getArray("saml_idp_certificates");
        long updatedByValue = rs.getLong("updated_by");
        Long updatedBy = rs.wasNull() ? null : updatedByValue;
        return new SsoConfiguration(rs.getLong("organization_id"), rs.getString("issuer"), rs.getString("client_id"),
                rs.getString("client_secret_enc"),
                domains == null ? List.of() : Arrays.asList((String[]) domains.getArray()),
                rs.getBoolean("enforced"), rs.getBoolean("jit_provisioning"), Role.valueOf(rs.getString("default_role")),
                rs.getBoolean("active"), rs.getTimestamp("updated_at").toInstant(),
                updatedBy, SsoProtocol.valueOf(rs.getString("protocol")), rs.getString("saml_idp_entity_id"),
                rs.getString("saml_sso_url"),
                certificates == null ? List.of() : Arrays.asList((String[]) certificates.getArray()));
    };

    private final JdbcTemplate jdbc;

    @Override
    public Optional<SsoConfiguration> find(long organizationId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM sso_configurations WHERE organization_id = ?", MAPPER,
                organizationId).stream().findFirst();
    }

    @Override
    public Optional<SsoConfiguration> findActiveByDomain(String domain) {
        return jdbc.query("SELECT " + COLUMNS + " FROM sso_configurations WHERE active AND ? = ANY (email_domains)",
                MAPPER, domain).stream().findFirst();
    }

    @Override
    public SsoConfiguration save(SsoConfiguration c) {
        jdbc.update("DELETE FROM sso_domain_claims WHERE organization_id = ?", c.organizationId());
        for (String domain : c.emailDomains()) {
            try {
                jdbc.update("INSERT INTO sso_domain_claims (domain, organization_id) VALUES (?, ?)", domain,
                        c.organizationId());
            } catch (DuplicateKeyException e) {
                throw new ConflictException("SSO_DOMAIN_TAKEN",
                        "The domain '" + domain + "' is already used for single sign-on by another organisation");
            }
        }
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("INSERT INTO sso_configurations (" + COLUMNS + ") "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (organization_id) DO UPDATE SET "
                    + "issuer = EXCLUDED.issuer, client_id = EXCLUDED.client_id, "
                    + "client_secret_enc = EXCLUDED.client_secret_enc, email_domains = EXCLUDED.email_domains, "
                    + "enforced = EXCLUDED.enforced, jit_provisioning = EXCLUDED.jit_provisioning, "
                    + "default_role = EXCLUDED.default_role, active = EXCLUDED.active, "
                    + "updated_at = EXCLUDED.updated_at, updated_by = EXCLUDED.updated_by, "
                    + "protocol = EXCLUDED.protocol, saml_idp_entity_id = EXCLUDED.saml_idp_entity_id, "
                    + "saml_sso_url = EXCLUDED.saml_sso_url, saml_idp_certificates = EXCLUDED.saml_idp_certificates");
            ps.setLong(1, c.organizationId());
            ps.setString(2, c.issuer());
            ps.setString(3, c.clientId());
            ps.setString(4, c.clientSecretEncrypted());
            ps.setArray(5, con.createArrayOf("text", c.emailDomains().toArray()));
            ps.setBoolean(6, c.enforced());
            ps.setBoolean(7, c.jitProvisioning());
            ps.setString(8, c.defaultRole().name());
            ps.setBoolean(9, c.active());
            ps.setTimestamp(10, Timestamp.from(c.updatedAt()));
            if (c.updatedBy() == null) {
                ps.setNull(11, Types.BIGINT);
            } else {
                ps.setLong(11, c.updatedBy());
            }
            ps.setString(12, c.protocol().name());
            ps.setString(13, c.samlIdpEntityId());
            ps.setString(14, c.samlSsoUrl());
            ps.setArray(15, con.createArrayOf("text", c.samlCertificates().toArray()));
            return ps;
        });
        return find(c.organizationId()).orElseThrow();
    }
}
