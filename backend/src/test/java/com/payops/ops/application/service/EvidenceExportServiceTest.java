package com.payops.ops.application.service;

import com.payops.audit.application.port.input.AuditQueryUseCase;
import com.payops.audit.application.port.input.AuditQueryUseCase.AnchorCheck;
import com.payops.audit.application.port.input.AuditQueryUseCase.ChainVerification;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.ops.application.port.input.EvidenceExportUseCase.EvidenceArchive;
import com.payops.ops.application.port.output.EvidenceArchiveWriter;
import com.payops.ops.application.port.output.EvidenceSource;
import com.payops.ops.domain.AccountSnapshot;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EvidenceExportServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-09T08:00:00Z");
    private static final Actor ACTOR = new Actor(5L, 42L, "ops@tenant.test", "OPERATIONS_MANAGER");
    private static final RequestContext CTX = new RequestContext("10.0.0.9", "test");

    private final RecordingSource source = new RecordingSource();
    private final CapturingWriter writer = new CapturingWriter();
    private final AuditQueryUseCase auditQuery = mock(AuditQueryUseCase.class);
    private final List<AuditEntry> audit = new ArrayList<>();
    private EvidenceExportService service;

    @BeforeEach
    void setUp() {
        when(auditQuery.verifyChain(anyLong())).thenReturn(new ChainVerification(true, 12, null, AnchorCheck.VERIFIED, 11L));
        service = new EvidenceExportService(source, writer, auditQuery, audit::add, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void thePackageHoldsEveryDocumentForTheCallersOrganisationOnly() {
        EvidenceArchive archive = service.export(ACTOR, null, null, CTX);

        assertThat(writer.documents).extracting(EvidenceArchiveWriter.Document::name).containsExactly(
                "README.txt", "users-and-roles.csv", "permission-matrix.csv", "sso-scim-settings.json",
                "audit-chain-verification.json", "audit-log.csv", "access-review.csv", "config-snapshot.json");
        assertThat(source.organizationsRead).containsOnly(42L);
        verify(auditQuery).verifyChain(42L);
        assertThat(source.auditFrom).isEqualTo(NOW.minus(Duration.ofDays(90)));
        assertThat(source.auditTo).isEqualTo(NOW);
        assertThat(archive.fileName()).isEqualTo("payops360-soc2-evidence-acme-20261209.zip");

        assertThat(audit).singleElement().satisfies(e -> {
            assertThat(e.action()).isEqualTo(AuditAction.EVIDENCE_EXPORTED);
            assertThat(e.organizationId()).isEqualTo(42L);
            assertThat(e.details()).containsEntry("sha256", "abc123").containsEntry("auditRows", "1");
        });
    }

    @Test
    void ssoSettingsNeverContainTheSecret() {
        service.export(ACTOR, null, null, CTX);
        EvidenceArchiveWriter.JsonDocument sso = (EvidenceArchiveWriter.JsonDocument) writer.byName("sso-scim-settings.json");
        assertThat(sso.content().toString()).contains("clientSecretStored=true").doesNotContain("s3cr3t");
    }

    @Test
    void theAccessReviewFlagsFindingsAndLeavesDecisionColumnsBlank() {
        service.export(ACTOR, null, null, CTX);
        EvidenceArchiveWriter.CsvDocument review = (EvidenceArchiveWriter.CsvDocument) writer.byName("access-review.csv");
        assertThat(review.header()).contains("findings", "decision (KEEP/CHANGE/REVOKE)", "reviewer");
        assertThat(review.rows()).singleElement().satisfies(row -> {
            assertThat(row.get(0)).isEqualTo("admin@acme.test");
            assertThat(row.get(7)).isEqualTo("INACTIVE_90_DAYS;PRIVILEGED_WITHOUT_MFA;MFA_NOT_ENROLLED");
            assertThat(row.get(8)).isEqualTo("");
        });
    }

    @Test
    void thePermissionMatrixCoversEveryRoleAndPermission() {
        EvidenceArchiveWriter.CsvDocument matrix = EvidenceExportService.permissionMatrix();
        assertThat(matrix.header()).containsExactly("permission", "ADMIN", "OPERATIONS_MANAGER", "ANALYST", "SUPPORT", "AUDITOR");
        assertThat(matrix.rows()).anySatisfy(row -> {
            assertThat(row.get(0)).isEqualTo("USER_MANAGE");
            assertThat(List.copyOf(row.subList(1, 6))).isEqualTo(List.of("Y", "", "", "", ""));
        });
    }

    @Test
    void thePeriodMustBeOrderedAndAtMostAYear() {
        assertThatThrownBy(() -> service.export(ACTOR, NOW, NOW.minusSeconds(1), CTX))
                .isInstanceOf(DomainException.class).extracting(e -> ((DomainException) e).code()).isEqualTo("INVALID_PERIOD");
        assertThatThrownBy(() -> service.export(ACTOR, NOW.minus(Duration.ofDays(400)), NOW, CTX))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("INVALID_PERIOD");
        assertThat(audit).isEmpty();
    }

    // ------------------------------------------------------------------ fakes

    static final class RecordingSource implements EvidenceSource {
        final List<Long> organizationsRead = new ArrayList<>();
        Instant auditFrom;
        Instant auditTo;

        @Override
        public OrganizationFacts organization(long organizationId) {
            organizationsRead.add(organizationId);
            return new OrganizationFacts(organizationId, "Acme", "acme", true, "Asia/Riyadh");
        }

        @Override
        public List<AccountSnapshot> accounts(long organizationId) {
            organizationsRead.add(organizationId);
            return List.of(new AccountSnapshot(1, "admin@acme.test", "Admin", "ADMIN", "ACTIVE", false,
                    NOW.minus(Duration.ofDays(100)), NOW.minus(Duration.ofDays(300)), NOW, false));
        }

        @Override
        public Optional<SsoFacts> sso(long organizationId) {
            organizationsRead.add(organizationId);
            return Optional.of(new SsoFacts("https://idp.test", "client", List.of("acme.test"), true, true, "ANALYST",
                    true, true, NOW));
        }

        @Override
        public ScimFacts scim(long organizationId) {
            organizationsRead.add(organizationId);
            return new ScimFacts(true, NOW, null, 3);
        }

        @Override
        public List<AuditRow> auditLog(long organizationId, Instant from, Instant to, int limit) {
            organizationsRead.add(organizationId);
            auditFrom = from;
            auditTo = to;
            return List.of(new AuditRow(1, NOW, "admin@acme.test", "LOGIN_SUCCESS", "USER", "1", "SUCCESS",
                    "10.0.0.1", "{}", "hash"));
        }

        @Override
        public Map<String, String> securityConfiguration() {
            return Map.of("payops.security.jwt.access-token-ttl", "15m");
        }
    }

    static final class CapturingWriter implements EvidenceArchiveWriter {
        List<Document> documents = List.of();

        @Override
        public Archive write(List<Document> documents, Object manifest) {
            this.documents = documents;
            return new Archive(new byte[]{1, 2, 3}, "abc123", documents.stream().map(Document::name).toList());
        }

        Document byName(String name) {
            return documents.stream().filter(d -> d.name().equals(name)).findFirst().orElseThrow();
        }
    }
}
