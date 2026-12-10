package com.payops.ops.application.service;

import com.payops.audit.application.port.input.AuditQueryUseCase;
import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.identity.domain.Permission;
import com.payops.identity.domain.Role;
import com.payops.ops.application.port.input.EvidenceExportUseCase;
import com.payops.ops.application.port.output.EvidenceArchiveWriter;
import com.payops.ops.application.port.output.EvidenceArchiveWriter.CsvDocument;
import com.payops.ops.application.port.output.EvidenceArchiveWriter.Document;
import com.payops.ops.application.port.output.EvidenceArchiveWriter.JsonDocument;
import com.payops.ops.application.port.output.EvidenceArchiveWriter.TextDocument;
import com.payops.ops.application.port.output.EvidenceSource;
import com.payops.ops.application.port.output.EvidenceSource.AuditRow;
import com.payops.ops.application.port.output.EvidenceSource.OrganizationFacts;
import com.payops.ops.domain.AccountSnapshot;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the SOC 2 Type I evidence package for the caller's organisation. Every document is
 * read with the caller's tenant scope and an explicit organisation filter, so the package can
 * only contain the caller's own data. Secrets never enter it: SSO shows only whether a client
 * secret is stored, SCIM only token dates, and the configuration snapshot lists policy values.
 */
@Service
public class EvidenceExportService implements EvidenceExportUseCase {

    /** Cap on audit rows per package; the manifest says when the period held more. */
    static final int MAX_AUDIT_ROWS = 100_000;
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final EvidenceSource source;
    private final EvidenceArchiveWriter writer;
    private final AuditQueryUseCase auditQuery;
    private final AuditTrail auditTrail;
    private final Clock clock;

    public EvidenceExportService(EvidenceSource source, EvidenceArchiveWriter writer, AuditQueryUseCase auditQuery,
                                 AuditTrail auditTrail, Clock clock) {
        this.source = source;
        this.writer = writer;
        this.auditQuery = auditQuery;
        this.auditTrail = auditTrail;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public EvidenceArchive export(Actor actor, Instant from, Instant to, RequestContext context) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant periodEnd = to == null ? now : to;
        Instant periodStart = from == null ? periodEnd.minus(Duration.ofDays(DEFAULT_PERIOD_DAYS)) : from;
        if (!periodStart.isBefore(periodEnd)) {
            throw new DomainException("INVALID_PERIOD", "from must be before to");
        }
        if (Duration.between(periodStart, periodEnd).compareTo(Duration.ofDays(MAX_PERIOD_DAYS)) > 0) {
            throw new DomainException("INVALID_PERIOD", "The audit period can cover at most " + MAX_PERIOD_DAYS + " days");
        }
        long org = actor.organizationId();
        OrganizationFacts organization = source.organization(org);
        List<AccountSnapshot> accounts = source.accounts(org);
        List<AuditRow> audit = source.auditLog(org, periodStart, periodEnd, MAX_AUDIT_ROWS + 1);
        boolean truncated = audit.size() > MAX_AUDIT_ROWS;
        if (truncated) {
            audit = audit.subList(0, MAX_AUDIT_ROWS);
        }
        AuditQueryUseCase.ChainVerification verification = auditQuery.verifyChain(org);

        List<Document> documents = new ArrayList<>();
        documents.add(new TextDocument("README.txt", readme(organization, periodStart, periodEnd, now)));
        documents.add(usersDocument(accounts));
        documents.add(permissionMatrix());
        documents.add(new JsonDocument("sso-scim-settings.json", ssoDocument(org)));
        documents.add(new JsonDocument("audit-chain-verification.json", verificationDocument(verification, now)));
        documents.add(auditDocument(audit));
        documents.add(accessReview(accounts, organization.mfaRequired(), now));
        documents.add(new JsonDocument("config-snapshot.json", configDocument(organization)));

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("package", "PayOps360 SOC 2 Type I evidence");
        manifest.put("organizationId", org);
        manifest.put("organizationName", organization.name());
        manifest.put("generatedAt", now.toString());
        manifest.put("generatedBy", actor.email());
        manifest.put("auditPeriodFrom", periodStart.toString());
        manifest.put("auditPeriodTo", periodEnd.toString());
        manifest.put("auditRows", audit.size());
        manifest.put("auditRowsTruncated", truncated);
        manifest.put("auditChainIntact", verification.intact());
        EvidenceArchiveWriter.Archive archive = writer.write(documents, manifest);

        String fileName = "payops360-soc2-evidence-" + organization.slug() + "-" + FILE_DATE.format(now) + ".zip";
        Map<String, String> details = new LinkedHashMap<>();
        details.put("from", periodStart.toString());
        details.put("to", periodEnd.toString());
        details.put("files", String.valueOf(archive.files().size()));
        details.put("auditRows", String.valueOf(audit.size()));
        details.put("sha256", archive.sha256());
        auditTrail.record(new AuditEntry(org, actor.userId(), actor.email(), AuditAction.EVIDENCE_EXPORTED,
                "EVIDENCE_PACKAGE", fileName, AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(),
                details, clock.instant()));
        return new EvidenceArchive(fileName, archive.content(), archive.sha256(), archive.files());
    }

    private static CsvDocument usersDocument(List<AccountSnapshot> accounts) {
        List<List<?>> rows = new ArrayList<>();
        for (AccountSnapshot a : accounts) {
            rows.add(List.of(a.userId(), a.email(), a.fullName(), a.role(), a.status(), a.mfaEnabled(),
                    text(a.lastLoginAt()), text(a.createdAt()), text(a.passwordChangedAt()), a.scimProvisioned()));
        }
        return new CsvDocument("users-and-roles.csv", List.of("user_id", "email", "full_name", "role", "status",
                "mfa_enabled", "last_login_at", "created_at", "password_changed_at", "scim_provisioned"), rows);
    }

    static CsvDocument permissionMatrix() {
        List<String> header = new ArrayList<>();
        header.add("permission");
        for (Role role : Role.values()) {
            header.add(role.name());
        }
        List<List<?>> rows = new ArrayList<>();
        for (Permission permission : Permission.values()) {
            List<Object> row = new ArrayList<>();
            row.add(permission.name());
            for (Role role : Role.values()) {
                row.add(role.permissions().contains(permission) ? "Y" : "");
            }
            rows.add(row);
        }
        return new CsvDocument("permission-matrix.csv", header, rows);
    }

    private Map<String, Object> ssoDocument(long org) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("sso", source.sso(org).<Object>map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("configured", true);
            m.put("protocol", "OIDC");
            m.put("issuer", s.issuer());
            m.put("clientId", s.clientId());
            m.put("emailDomains", s.emailDomains());
            m.put("enforced", s.enforced());
            m.put("jitProvisioning", s.jitProvisioning());
            m.put("defaultRole", s.defaultRole());
            m.put("active", s.active());
            m.put("clientSecretStored", s.clientSecretStored());
            m.put("updatedAt", text(s.updatedAt()));
            return m;
        }).orElse(Map.of("configured", false)));
        EvidenceSource.ScimFacts scim = source.scim(org);
        Map<String, Object> scimDoc = new LinkedHashMap<>();
        scimDoc.put("tokenActive", scim.tokenActive());
        scimDoc.put("tokenCreatedAt", text(scim.tokenCreatedAt()));
        scimDoc.put("tokenLastUsedAt", text(scim.tokenLastUsedAt()));
        scimDoc.put("provisionedUsers", scim.provisionedUsers());
        doc.put("scim", scimDoc);
        doc.put("note", "Secrets are never exported: the OIDC client secret and SCIM tokens are stored encrypted or "
                + "hashed and only their presence is reported.");
        return doc;
    }

    private static Map<String, Object> verificationDocument(AuditQueryUseCase.ChainVerification v, Instant now) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("verifiedAt", now.toString());
        doc.put("intact", v.intact());
        doc.put("entriesChecked", v.entriesChecked());
        doc.put("firstBrokenEntryId", v.firstBrokenEntryId());
        doc.put("anchor", v.anchor() == null ? null : v.anchor().name());
        doc.put("anchoredEntryId", v.anchoredEntryId());
        doc.put("method", "HMAC-SHA256 chain recomputed from the first entry (same check as GET /api/v1/audit/verify), "
                + "compared with the newest S3 Object Lock anchor");
        return doc;
    }

    private static CsvDocument auditDocument(List<AuditRow> audit) {
        List<List<?>> rows = new ArrayList<>(audit.size());
        for (AuditRow r : audit) {
            rows.add(java.util.Arrays.asList(r.id(), text(r.occurredAt()), r.actorEmail(), r.action(),
                    r.resourceType(), r.resourceId(), r.outcome(), r.ipAddress(), r.details(), r.entryHash()));
        }
        return new CsvDocument("audit-log.csv", List.of("id", "occurred_at", "actor", "action", "resource_type",
                "resource_id", "outcome", "ip_address", "details", "entry_hash"), rows);
    }

    static CsvDocument accessReview(List<AccountSnapshot> accounts, boolean mfaRequired, Instant now) {
        List<List<?>> rows = new ArrayList<>();
        for (AccountSnapshot a : accounts) {
            Long idleDays = a.lastLoginAt() == null ? null : Duration.between(a.lastLoginAt(), now).toDays();
            String findings = a.findings(mfaRequired, now).stream().map(Enum::name).collect(Collectors.joining(";"));
            rows.add(java.util.Arrays.asList(a.email(), a.fullName(), a.role(), a.status(), a.mfaEnabled(),
                    text(a.lastLoginAt()), idleDays, findings, "", "", "", ""));
        }
        return new CsvDocument("access-review.csv", List.of("email", "full_name", "role", "status", "mfa_enabled",
                "last_login_at", "days_since_login", "findings", "decision (KEEP/CHANGE/REVOKE)", "reviewer",
                "review_date", "comment"), rows);
    }

    private Map<String, Object> configDocument(OrganizationFacts organization) {
        Map<String, Object> doc = new LinkedHashMap<>();
        Map<String, Object> org = new LinkedHashMap<>();
        org.put("mfaRequired", organization.mfaRequired());
        org.put("timeZone", organization.timeZone());
        doc.put("organization", org);
        doc.put("platform", source.securityConfiguration());
        doc.put("roles", java.util.Arrays.stream(Role.values()).map(Enum::name).toList());
        return doc;
    }

    private static String readme(OrganizationFacts org, Instant from, Instant to, Instant now) {
        return """
                PayOps360 SOC 2 Type I evidence package
                Organisation: %s (id %d)
                Generated:    %s
                Audit period: %s to %s (UTC)

                users-and-roles.csv            Every user with role, status, MFA, last sign-in (CC6.1, CC6.2)
                permission-matrix.csv          Role to permission mapping enforced by the API (CC6.1, CC6.3)
                sso-scim-settings.json         Single sign-on and SCIM provisioning set-up, no secrets (CC6.1, CC6.2)
                audit-chain-verification.json  Tamper-evidence check of the audit trail (CC7.2, CC4.1)
                audit-log.csv                  Audit trail of the period (CC7.2, CC7.3)
                access-review.csv              Access review sheet with findings; fill in decision and reviewer (CC6.2, CC6.3)
                config-snapshot.json           Rate limits, session lifetimes, lockout and password policy (CC6.1, CC6.6)
                manifest.json                  SHA-256 of every file in this package

                The export itself is recorded in the audit trail (EVIDENCE_EXPORTED) with the SHA-256 of this ZIP.
                Control mapping: docs/SOC2-TYPE1-EVIDENCE.md in the PayOps360 repository.
                """.formatted(org.name(), org.id(), now, from, to);
    }

    private static String text(Instant instant) {
        return instant == null ? "" : instant.toString();
    }
}
