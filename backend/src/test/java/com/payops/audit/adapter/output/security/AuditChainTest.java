package com.payops.audit.adapter.output.security;

import com.payops.audit.application.port.input.AuditQueryUseCase.AnchorCheck;
import com.payops.audit.application.port.input.AuditQueryUseCase.ChainVerification;
import com.payops.audit.application.port.output.AuditAnchorStore;
import com.payops.audit.application.port.output.AuditRepository;
import com.payops.audit.application.port.output.AuditSealer;
import com.payops.audit.application.service.AuditAnchoringService;
import com.payops.audit.application.service.AuditService;
import com.payops.audit.domain.AuditAnchor;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.audit.domain.StoredAuditEntry;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditChainTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final String KEY_A = "dGVzdC1vbmx5LWF1ZGl0LWhtYWMta2V5LWZvci1pdC10ZXN0cyEh";
    private static final String KEY_B = "c2Vjb25kLXRlc3Qtb25seS1hdWRpdC1obWFjLWtleS0yNTYtYml0";

    private final InMemoryAudit repository = new InMemoryAudit();
    private final InMemoryAnchors anchors = new InMemoryAnchors();
    private AuditAnchorStore anchorStore = new AuditAnchorStore() {
        @Override
        public boolean enabled() {
            return false;
        }

        @Override
        public void publish(AuditAnchor anchor) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AuditAnchor> latest(long organizationId) {
            return Optional.empty();
        }
    };

    @Test
    void validChainVerifies() {
        AuditService service = service("k1:" + KEY_A);
        record(service, "one", "two", "three");

        assertChain(service.verifyChain(1L), true, 3, null);
        assertThat(repository.rows).allSatisfy(r -> {
            assertThat(r.algorithm()).isEqualTo("HMAC-SHA256");
            assertThat(r.keyId()).isEqualTo("k1");
        });
    }

    @Test
    void sealCannotBeRecomputedWithoutTheKey() {
        AuditService service = service("k1:" + KEY_A);
        record(service, "one", "two");
        // An attacker with DB access edits row 2 and recomputes a plain SHA-256 or a guessed HMAC.
        StoredAuditEntry original = repository.rows.get(1);
        AuditEntry forged = entry("forged");
        String forgedHash = sha256(forged.canonical(original.previousHash()));
        repository.rows.set(1, new StoredAuditEntry(2, forged, original.previousHash(), forgedHash,
                "HMAC-SHA256", "k1"));

        assertChain(service.verifyChain(1L), false, 1, 2L);
    }

    @Test
    void deletedHeadIsDetected() {
        AuditService service = service("k1:" + KEY_A);
        record(service, "one", "two");
        repository.rows.remove(0);

        assertThat(service.verifyChain(1L).intact()).isFalse();
    }

    @Test
    void downgradeToLegacyHashAfterHmacIsDetected() {
        AuditService service = service("k1:" + KEY_A);
        record(service, "one");
        StoredAuditEntry head = repository.rows.get(0);
        AuditEntry appended = entry("appended without the key");
        repository.rows.add(new StoredAuditEntry(2, appended, head.entryHash(),
                sha256(appended.canonical(head.entryHash())), "SHA-256", null));

        assertChain(service.verifyChain(1L), false, 1, 2L);
    }

    @Test
    void legacyRowsThenHmacRowsVerify() {
        AuditEntry legacy = entry("before V6");
        String legacyHash = sha256(legacy.canonical(null));
        repository.rows.add(new StoredAuditEntry(1, legacy, null, legacyHash, "SHA-256", null));
        AuditService service = service("k1:" + KEY_A);
        record(service, "after V6");

        assertChain(service.verifyChain(1L), true, 2, null);
    }

    @Test
    void rotatedKeyStillVerifiesOlderEntries() {
        record(service("k1:" + KEY_A), "old key");
        AuditService rotated = service("k2:" + KEY_B + ",k1:" + KEY_A);
        record(rotated, "new key");

        assertThat(repository.rows.get(1).keyId()).isEqualTo("k2");
        assertThat(rotated.verifyChain(1L).intact()).isTrue();
        // Dropping the old key makes old entries unverifiable.
        assertThat(service("k2:" + KEY_B).verifyChain(1L).intact()).isFalse();
    }

    @Test
    void timeIsKeptAtTheDatabasePrecision() {
        AuditEntry entry = entryAt(Instant.parse("2026-12-07T10:00:56.4779996Z"));
        assertThat(entry.occurredAt()).isEqualTo(Instant.parse("2026-12-07T10:00:56.477999Z"));
    }

    @Test
    void rowSealedBeforeTheDatabaseRoundedItsTimeStillVerifies() {
        // Before truncation existed, ...56.4779996 was sealed as millisecond 477 and stored
        // by PostgreSQL as ...56.478000 (millisecond 478).
        AuditEntry sealedAs = entryAt(Instant.parse("2026-12-07T10:00:56.477Z"));
        AuditEntry storedAs = entryAt(Instant.parse("2026-12-07T10:00:56.478Z"));
        AuditService service = service("k1:" + KEY_A);
        AuditSealer.Seal seal = new HmacAuditSealer("k1:" + KEY_A, testEnvironment()).seal(sealedAs.canonical(null));
        repository.rows.add(new StoredAuditEntry(1, storedAs, null, seal.value(), seal.algorithm(), seal.keyId()));
        record(service, "next");

        assertChain(service.verifyChain(1L), true, 2, null);
    }

    @Test
    void roundingToleranceOnlyAppliesOnAnExactMillisecond() {
        AuditEntry sealedAs = entryAt(Instant.parse("2026-12-07T10:00:56.477Z"));
        AuditEntry storedAs = entryAt(Instant.parse("2026-12-07T10:00:56.478001Z"));
        AuditSealer.Seal seal = new HmacAuditSealer("k1:" + KEY_A, testEnvironment()).seal(sealedAs.canonical(null));
        repository.rows.add(new StoredAuditEntry(1, storedAs, null, seal.value(), seal.algorithm(), seal.keyId()));

        assertThat(storedAs.canonicalBeforeRounding(null)).isNull();
        assertThat(service("k1:" + KEY_A).verifyChain(1L).intact()).isFalse();
    }

    // ------------------------------------------------------------- external anchors

    @Test
    void anchoredChainVerifiesAgainstItsAnchor() {
        anchorStore = anchors;
        AuditService service = service("k1:" + KEY_A);
        record(service, "one", "two");
        assertThat(anchoring().anchorChainHeads()).isEqualTo(1);
        record(service, "three");

        ChainVerification result = service.verifyChain(1L);
        assertThat(result.intact()).isTrue();
        assertThat(result.anchor()).isEqualTo(AnchorCheck.VERIFIED);
        assertThat(result.anchoredEntryId()).isEqualTo(2L);
    }

    @Test
    void chainRewrittenWithTheKeyFailsAgainstTheAnchor() {
        anchorStore = anchors;
        AuditService service = service("k1:" + KEY_A);
        record(service, "one", "two");
        anchoring().anchorChainHeads();
        // An insider with database access AND the HMAC key rewrites entry 1 and re-seals the
        // whole chain: the database chain is self-consistent again, but entry 2's seal changes.
        List<StoredAuditEntry> original = List.copyOf(repository.rows);
        repository.rows.clear();
        record(service, "rewritten", "two");
        assertThat(repository.rows.get(1).entryHash()).isNotEqualTo(original.get(1).entryHash());

        ChainVerification result = service.verifyChain(1L);
        assertThat(result.intact()).isFalse();
        assertThat(result.anchor()).isEqualTo(AnchorCheck.MISMATCH);
        assertThat(result.firstBrokenEntryId()).isEqualTo(2L);
    }

    @Test
    void truncationAfterTheAnchorIsDetected() {
        anchorStore = anchors;
        AuditService service = service("k1:" + KEY_A);
        record(service, "one", "two", "three");
        anchoring().anchorChainHeads();
        repository.rows.remove(2);

        ChainVerification result = service.verifyChain(1L);
        assertThat(result.intact()).isFalse();
        assertThat(result.anchor()).isEqualTo(AnchorCheck.MISMATCH);
        assertThat(result.firstBrokenEntryId()).isEqualTo(3L);
    }

    @Test
    void unreadableAnchorStoreIsReportedNotHidden() {
        anchorStore = new InMemoryAnchors() {
            @Override
            public Optional<AuditAnchor> latest(long organizationId) {
                throw new IllegalStateException("S3 down");
            }
        };
        AuditService service = service("k1:" + KEY_A);
        record(service, "one");

        ChainVerification result = service.verifyChain(1L);
        assertThat(result.intact()).isTrue();
        assertThat(result.anchor()).isEqualTo(AnchorCheck.UNAVAILABLE);
    }

    @Test
    void anchoringWritesOnlyChainsThatGrew() {
        anchorStore = anchors;
        AuditService service = service("k1:" + KEY_A);
        record(service, "one");
        AuditAnchoringService anchoring = anchoring();
        assertThat(anchoring.anchorChainHeads()).isEqualTo(1);
        assertThat(anchoring.anchorChainHeads()).isZero();
        record(service, "two");
        assertThat(anchoring.anchorChainHeads()).isEqualTo(1);
        assertThat(anchors.latest(1L).orElseThrow().entryId()).isEqualTo(2L);
    }

    @Test
    void withoutAStoreAnchoringIsOffAndSaysSo() {
        AuditService service = service("k1:" + KEY_A);
        record(service, "one");
        assertThat(anchoring().anchorChainHeads()).isZero();
        assertThat(service.verifyChain(1L).anchor()).isEqualTo(AnchorCheck.NOT_CONFIGURED);
    }

    @Test
    void rejectsMissingShortOrDevKeysOutsideDev() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        assertThatThrownBy(() -> new HmacAuditSealer("", prod)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new HmacAuditSealer("k1:c2hvcnQ=", prod)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new HmacAuditSealer("dev-1:ZGV2LW9ubHktYXVkaXQtaG1hYy1rZXktcGF5b3BzMzYwLSEh", prod))
                .isInstanceOf(IllegalStateException.class);
    }

    // ------------------------------------------------------------------ helpers

    private AuditService service(String keys) {
        return new AuditService(repository, new HmacAuditSealer(keys, testEnvironment()), anchorStore);
    }

    private AuditAnchoringService anchoring() {
        return new AuditAnchoringService(repository, anchorStore, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static void assertChain(ChainVerification result, boolean intact, long checked, Long firstBroken) {
        assertThat(result.intact()).isEqualTo(intact);
        assertThat(result.entriesChecked()).isEqualTo(checked);
        assertThat(result.firstBrokenEntryId()).isEqualTo(firstBroken);
    }

    private static MockEnvironment testEnvironment() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");
        return env;
    }

    private static AuditEntry entryAt(Instant occurredAt) {
        return new AuditEntry(1L, 2L, "a@b.com", AuditAction.LOGIN_SUCCESS, "USER", "2", AuditOutcome.SUCCESS,
                "10.0.0.1", "ua", Map.of(), occurredAt);
    }

    private static void record(AuditService service, String... notes) {
        for (String note : notes) {
            service.record(entry(note));
        }
    }

    private static AuditEntry entry(String note) {
        return new AuditEntry(1L, 2L, "a@b.com", AuditAction.LOGIN_SUCCESS, "USER", "2", AuditOutcome.SUCCESS,
                "10.0.0.1", "ua", Map.of("note", note), NOW);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class InMemoryAudit implements AuditRepository {
        final List<StoredAuditEntry> rows = new ArrayList<>();

        @Override
        public void appendChained(AuditEntry entry, AuditSealer sealer) {
            String previous = rows.isEmpty() ? null : rows.get(rows.size() - 1).entryHash();
            AuditSealer.Seal seal = sealer.seal(entry.canonical(previous));
            rows.add(new StoredAuditEntry(rows.size() + 1, entry, previous, seal.value(), seal.algorithm(), seal.keyId()));
        }

        @Override
        public PageResult<StoredAuditEntry> search(long organizationId, String action, PageQuery page) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<StoredAuditEntry> chronological(long organizationId, long afterId, int limit) {
            return rows.stream().filter(r -> r.id() > afterId).limit(limit).toList();
        }

        @Override
        public List<ChainHead> chainHeads() {
            if (rows.isEmpty()) {
                return List.of();
            }
            StoredAuditEntry last = rows.get(rows.size() - 1);
            return List.of(new ChainHead(1L, last.id(), last.entryHash()));
        }
    }

    private static class InMemoryAnchors implements AuditAnchorStore {
        private final TreeMap<Long, AuditAnchor> byEntry = new TreeMap<>();

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public void publish(AuditAnchor anchor) {
            byEntry.put(anchor.entryId(), anchor);
        }

        @Override
        public Optional<AuditAnchor> latest(long organizationId) {
            return byEntry.isEmpty() ? Optional.empty() : Optional.of(byEntry.lastEntry().getValue());
        }
    }
}
