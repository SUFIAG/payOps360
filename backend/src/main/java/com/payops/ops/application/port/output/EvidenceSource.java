package com.payops.ops.application.port.output;

import com.payops.ops.domain.AccountSnapshot;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Read-only access to the data a SOC 2 evidence package contains. Every method is scoped to one organisation. */
public interface EvidenceSource {

    OrganizationFacts organization(long organizationId);

    List<AccountSnapshot> accounts(long organizationId);

    /** OIDC set-up without the client secret (only whether one is stored). */
    Optional<SsoFacts> sso(long organizationId);

    ScimFacts scim(long organizationId);

    /** Audit rows of the period, oldest first, at most {@code limit}. */
    List<AuditRow> auditLog(long organizationId, Instant from, Instant to, int limit);

    /** Security-relevant configuration (rate limits, session lifetimes, password policy). Never secrets. */
    Map<String, String> securityConfiguration();

    record OrganizationFacts(long id, String name, String slug, boolean mfaRequired, String timeZone) {
    }

    record SsoFacts(String issuer, String clientId, List<String> emailDomains, boolean enforced,
                    boolean jitProvisioning, String defaultRole, boolean active, boolean clientSecretStored,
                    Instant updatedAt) {
    }

    record ScimFacts(boolean tokenActive, Instant tokenCreatedAt, Instant tokenLastUsedAt, long provisionedUsers) {
    }

    record AuditRow(long id, Instant occurredAt, String actorEmail, String action, String resourceType,
                    String resourceId, String outcome, String ipAddress, String details, String entryHash) {
    }
}
