package com.payops.ops.adapter.output.persistence;

import com.payops.ops.application.port.output.EvidenceSource;
import com.payops.ops.domain.AccountSnapshot;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Evidence reads. Every query filters on the organisation explicitly, in addition to the
 * row-level security of the caller's tenant scope ({@code users} and {@code organizations}
 * have no RLS, so the explicit filter is what isolates them).
 */
@Component
@RequiredArgsConstructor
class JdbcEvidenceSource implements EvidenceSource {

    /** Configuration keys copied into the snapshot. None of them is a secret. */
    private static final List<String> CONFIG_KEYS = List.of(
            "payops.security.jwt.access-token-ttl",
            "payops.security.jwt.mfa-token-ttl",
            "payops.security.refresh-token-ttl",
            "payops.security.cookie-secure",
            "payops.security.allowed-origins",
            "payops.security.lockout.max-failed-attempts",
            "payops.security.lockout.lock-duration",
            "payops.security.lockout.max-ip-failures-per15-minutes",
            "payops.security.rate-limit.login-per-ip-per-minute",
            "payops.security.rate-limit.api-per-user-per-minute",
            "payops.security.password.min-length",
            "payops.security.password.history-depth",
            "payops.security.password.max-age-days",
            "payops.onboarding.self-signup-enabled",
            "payops.onboarding.new-organization-mfa-required",
            "payops.onboarding.recovery-per-ip-per-minute",
            "payops.redis.enabled",
            "payops.operations.retention-days",
            "payops.retention.security-log-days",
            "payops.retention.housekeeping-days");

    private final JdbcTemplate jdbc;
    private final Environment environment;

    @Override
    public OrganizationFacts organization(long organizationId) {
        return jdbc.query("SELECT id, name, slug, mfa_required, time_zone FROM organizations WHERE id = ?",
                        (rs, n) -> new OrganizationFacts(rs.getLong("id"), rs.getString("name"), rs.getString("slug"),
                                rs.getBoolean("mfa_required"), rs.getString("time_zone")), organizationId)
                .stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Organization", String.valueOf(organizationId)));
    }

    @Override
    public List<AccountSnapshot> accounts(long organizationId) {
        return jdbc.query("""
                SELECT u.id, u.email, u.full_name, u.role, u.status, u.mfa_enabled, u.last_login_at, u.created_at,
                       u.password_changed_at, EXISTS (SELECT 1 FROM scim_user_links l WHERE l.user_id = u.id) AS scim
                FROM users u
                WHERE u.organization_id = ?
                ORDER BY lower(u.email)
                """, (rs, n) -> new AccountSnapshot(rs.getLong("id"), rs.getString("email"), rs.getString("full_name"),
                rs.getString("role"), rs.getString("status"), rs.getBoolean("mfa_enabled"),
                JdbcStatusIncidentRepository.instant(rs, "last_login_at"),
                JdbcStatusIncidentRepository.instant(rs, "created_at"),
                JdbcStatusIncidentRepository.instant(rs, "password_changed_at"), rs.getBoolean("scim")), organizationId);
    }

    @Override
    public Optional<SsoFacts> sso(long organizationId) {
        return jdbc.query("""
                SELECT issuer, client_id, email_domains, enforced, jit_provisioning, default_role, active,
                       (client_secret_enc IS NOT NULL AND client_secret_enc <> '') AS has_secret, updated_at
                FROM sso_configurations WHERE organization_id = ?
                """, (rs, n) -> {
            Array domains = rs.getArray("email_domains");
            return new SsoFacts(rs.getString("issuer"), rs.getString("client_id"),
                    domains == null ? List.of() : Arrays.asList((String[]) domains.getArray()),
                    rs.getBoolean("enforced"), rs.getBoolean("jit_provisioning"), rs.getString("default_role"),
                    rs.getBoolean("active"), rs.getBoolean("has_secret"),
                    JdbcStatusIncidentRepository.instant(rs, "updated_at"));
        }, organizationId).stream().findFirst();
    }

    @Override
    public ScimFacts scim(long organizationId) {
        List<ScimFacts> token = jdbc.query("""
                SELECT created_at, last_used_at FROM scim_tokens
                WHERE organization_id = ? AND revoked_at IS NULL
                """, (rs, n) -> new ScimFacts(true, JdbcStatusIncidentRepository.instant(rs, "created_at"),
                JdbcStatusIncidentRepository.instant(rs, "last_used_at"), 0), organizationId);
        Long provisioned = jdbc.queryForObject("SELECT count(*) FROM scim_user_links WHERE organization_id = ?",
                Long.class, organizationId);
        long count = provisioned == null ? 0 : provisioned;
        return token.isEmpty() ? new ScimFacts(false, null, null, count)
                : new ScimFacts(true, token.get(0).tokenCreatedAt(), token.get(0).tokenLastUsedAt(), count);
    }

    @Override
    public List<AuditRow> auditLog(long organizationId, Instant from, Instant to, int limit) {
        return jdbc.query("""
                SELECT id, occurred_at, actor_email, action, resource_type, resource_id, outcome, ip_address,
                       details::TEXT AS details, entry_hash
                FROM audit_logs
                WHERE organization_id = ? AND occurred_at >= ? AND occurred_at < ?
                ORDER BY id
                LIMIT ?
                """, (rs, n) -> new AuditRow(rs.getLong("id"), JdbcStatusIncidentRepository.instant(rs, "occurred_at"),
                rs.getString("actor_email"), rs.getString("action"), rs.getString("resource_type"),
                rs.getString("resource_id"), rs.getString("outcome"), rs.getString("ip_address"),
                rs.getString("details"), rs.getString("entry_hash")),
                organizationId, Timestamp.from(from), Timestamp.from(to), limit);
    }

    @Override
    public Map<String, String> securityConfiguration() {
        Map<String, String> snapshot = new LinkedHashMap<>();
        for (String key : CONFIG_KEYS) {
            snapshot.put(key, environment.getProperty(key, "(default)"));
        }
        snapshot.put("spring.profiles.active", String.join(",", environment.getActiveProfiles()));
        snapshot.put("payops.audit.anchor.bucket-configured",
                String.valueOf(!environment.getProperty("payops.audit.anchor.bucket", "").isBlank()));
        return snapshot;
    }
}
