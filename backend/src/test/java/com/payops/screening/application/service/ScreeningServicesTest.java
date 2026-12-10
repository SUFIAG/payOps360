package com.payops.screening.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.screening.application.port.input.SanctionsListUseCase.RefreshOutcome;
import com.payops.screening.application.port.input.ScreeningReviewUseCase.ReviewResult;
import com.payops.screening.application.port.input.ScreeningUseCase.CheckResult;
import com.payops.screening.application.port.input.ScreeningUseCase.ScreeningResult;
import com.payops.screening.application.port.output.PaymentScreeningGateway;
import com.payops.screening.application.port.output.PaymentScreeningGateway.PaymentOutcome;
import com.payops.screening.application.port.output.SanctionsListSource;
import com.payops.screening.application.port.output.SanctionsRepository;
import com.payops.screening.application.port.output.ScreeningHitRepository;
import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.HitStatus;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.ListVersion;
import com.payops.screening.domain.SanctionsEntry;
import com.payops.screening.domain.ScreeningHit;
import com.payops.screening.domain.ScreeningStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScreeningServicesTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-07T03:00:00Z"), ZoneOffset.UTC);
    private static final Actor REVIEWER = new Actor(5, 1, "compliance@acme.test", "ADMIN");
    private static final RequestContext CONTEXT = new RequestContext("10.0.0.1", "test");

    private final List<AuditEntry> audits = new ArrayList<>();
    private final AuditTrail auditTrail = audits::add;
    private final FakeHits hits = new FakeHits();
    private final FakeSanctions sanctions = new FakeSanctions();
    private final SanctionsIndexHolder holder = new SanctionsIndexHolder();
    private final ScreeningService screening = new ScreeningService(holder, hits, auditTrail,
            new ScreeningSettings(0.90, Set.of("ir", "KP", "SY", "CU")), CLOCK);

    // ------------------------------------------------------------------ screening

    @Test
    void nameMatchIsStoredAsOpenHitAndAudited() {
        loadLists(entries(ListSource.OFAC_SDN, 3));
        ScreeningResult result = screening.screen(1, "PAY-1", "Saddam Hussein", "SA");

        assertThat(result.status()).isEqualTo(ScreeningStatus.POTENTIAL_MATCH);
        assertThat(result.matches()).singleElement().satisfies(m -> {
            assertThat(m.listSource()).isEqualTo(ListSource.OFAC_SDN);
            assertThat(m.listRef()).isEqualTo("2674");
        });
        assertThat(hits.saved).singleElement().satisfies(h -> {
            assertThat(h.status()).isEqualTo(HitStatus.OPEN);
            assertThat(h.screenedName()).isEqualTo("Saddam Hussein");
            assertThat(h.paymentReference()).isEqualTo("PAY-1");
        });
        assertThat(audits).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo(AuditAction.SCREENING_HIT);
            assertThat(a.details()).doesNotContainValue("Saddam Hussein");
        });
    }

    @Test
    void highRiskCountryIsAPotentialMatchEvenWithoutLists() {
        ScreeningResult result = screening.screen(1, "PAY-2", null, "ir");
        assertThat(result.status()).isEqualTo(ScreeningStatus.POTENTIAL_MATCH);
        assertThat(result.matches()).singleElement()
                .satisfies(m -> assertThat(m.listSource()).isEqualTo(ListSource.COUNTRY));
        assertThat(hits.saved).singleElement().satisfies(h -> assertThat(h.listRef()).isEqualTo("IR"));
    }

    @Test
    void cleanNameIsClearAndNothingIsStored() {
        loadLists(entries(ListSource.OFAC_SDN, 3));
        assertThat(screening.screen(1, "PAY-3", "Fatima Zahra Benali", "SA").status()).isEqualTo(ScreeningStatus.CLEAR);
        assertThat(hits.saved).isEmpty();
        assertThat(audits).isEmpty();
    }

    @Test
    void namesAreNotScreenedWhileNoListIsLoaded() {
        assertThat(screening.screen(1, "PAY-4", "Saddam Hussein", "SA").status())
                .isEqualTo(ScreeningStatus.NOT_SCREENED);
        assertThat(screening.screen(1, "PAY-5", null, "SA").status()).isEqualTo(ScreeningStatus.CLEAR);
    }

    @Test
    void adHocCheckReturnsCandidatesWithoutStoringAnything() {
        loadLists(entries(ListSource.OFAC_SDN, 3));
        CheckResult result = screening.check("Sadam Husein", "KP");
        assertThat(result.status()).isEqualTo(ScreeningStatus.POTENTIAL_MATCH);
        assertThat(result.countryHighRisk()).isTrue();
        assertThat(result.listsLoaded()).isTrue();
        assertThat(result.candidates()).isNotEmpty().hasSizeLessThanOrEqualTo(5);
        assertThat(result.candidates().get(0).listRef()).isEqualTo("2674");
        assertThat(hits.saved).isEmpty();
    }

    // -------------------------------------------------------------------- refresh

    @Test
    void refreshAppliesNewListsReloadsIndexAndAudits() {
        SanctionsListService lists = listService(source(ListSource.OFAC_SDN, entries(ListSource.OFAC_SDN, 3), "a"));
        List<RefreshOutcome> outcomes = lists.refreshScheduled();

        assertThat(outcomes).singleElement().satisfies(o -> assertThat(o.status()).isEqualTo(ListVersion.Status.APPLIED));
        assertThat(sanctions.entries.get(ListSource.OFAC_SDN)).hasSize(3);
        assertThat(holder.index().entryCount()).isEqualTo(3);
        assertThat(audits).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo(AuditAction.SANCTIONS_LIST_REFRESHED);
            assertThat(a.organizationId()).isNull();
        });
    }

    @Test
    void unchangedDownloadIsSkipped() {
        listService(source(ListSource.OFAC_SDN, entries(ListSource.OFAC_SDN, 3), "a")).refreshScheduled();
        List<RefreshOutcome> second = listService(source(ListSource.OFAC_SDN, entries(ListSource.OFAC_SDN, 3), "a"))
                .refreshScheduled();
        assertThat(second.get(0).status()).isEqualTo(ListVersion.Status.UNCHANGED);
    }

    @Test
    void refreshThatDropsMoreThanHalfTheListIsRefused() {
        listService(source(ListSource.OFAC_SDN, entries(ListSource.OFAC_SDN, 10), "a")).refreshScheduled();
        List<RefreshOutcome> shrunk = listService(source(ListSource.OFAC_SDN, entries(ListSource.OFAC_SDN, 4), "b"))
                .refreshScheduled();

        assertThat(shrunk.get(0).status()).isEqualTo(ListVersion.Status.REJECTED);
        assertThat(sanctions.entries.get(ListSource.OFAC_SDN)).hasSize(10);
        assertThat(audits.get(audits.size() - 1).outcome()).isEqualTo(AuditOutcome.FAILURE);
    }

    @Test
    void failedDownloadKeepsTheLoadedListAndOtherSourcesStillRefresh() {
        SanctionsListSource broken = new SanctionsListSource() {
            @Override
            public ListSource source() {
                return ListSource.OFAC_SDN;
            }

            @Override
            public Snapshot fetch() {
                throw new IllegalStateException("network down");
            }
        };
        List<RefreshOutcome> outcomes = listService(broken,
                source(ListSource.UN_CONSOLIDATED, entries(ListSource.UN_CONSOLIDATED, 2), "u")).refreshScheduled();
        assertThat(outcomes).extracting(RefreshOutcome::status)
                .containsExactly(ListVersion.Status.FAILED, ListVersion.Status.APPLIED);
        assertThat(holder.index().entryCount()).isEqualTo(2);
    }

    @Test
    void manualRefreshIsAuditedOnTheOperatorsOrganisation() {
        listService(source(ListSource.OFAC_SDN, entries(ListSource.OFAC_SDN, 3), "a")).refresh(REVIEWER, CONTEXT);
        assertThat(audits.get(0).organizationId()).isEqualTo(1L);
        assertThat(audits.get(0).details()).containsEntry("trigger", "MANUAL");
    }

    // --------------------------------------------------------------------- review

    @Test
    void confirmedHitStopsThePayment() {
        FakePayments payments = new FakePayments();
        ScreeningReviewService reviews = new ScreeningReviewService(hits, payments, auditTrail, CLOCK);
        long id = hits.add("PAY-9");

        ReviewResult result = reviews.review(REVIEWER, id, HitStatus.CONFIRMED, "Matches passport", CONTEXT);

        assertThat(result.hit().status()).isEqualTo(HitStatus.CONFIRMED);
        assertThat(result.hit().reviewedBy()).isEqualTo("compliance@acme.test");
        assertThat(result.paymentScreeningStatus()).isEqualTo("CONFIRMED_MATCH");
        assertThat(payments.calls).containsExactly("confirm:PAY-9");
        assertThat(audits).extracting(AuditEntry::action).containsExactly(AuditAction.SCREENING_HIT_REVIEWED);
        assertThatThrownBy(() -> reviews.review(REVIEWER, id, HitStatus.FALSE_POSITIVE, "again", CONTEXT))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void paymentIsClearedOnlyWhenItsLastOpenHitIsAFalsePositive() {
        FakePayments payments = new FakePayments();
        ScreeningReviewService reviews = new ScreeningReviewService(hits, payments, auditTrail, CLOCK);
        long first = hits.add("PAY-7");
        long second = hits.add("PAY-7");

        ReviewResult partial = reviews.review(REVIEWER, first, HitStatus.FALSE_POSITIVE, "Different DOB", CONTEXT);
        assertThat(partial.paymentScreeningStatus()).isNull();
        assertThat(payments.calls).isEmpty();

        reviews.review(REVIEWER, second, HitStatus.FALSE_POSITIVE, "Different DOB", CONTEXT);
        assertThat(payments.calls).containsExactly("clear:PAY-7");
    }

    @Test
    void reviewNeedsAValidDecisionAndANote() {
        ScreeningReviewService reviews = new ScreeningReviewService(hits, new FakePayments(), auditTrail, CLOCK);
        long id = hits.add("PAY-8");
        assertThatThrownBy(() -> reviews.review(REVIEWER, id, HitStatus.OPEN, "note", CONTEXT))
                .hasMessageContaining("FALSE_POSITIVE or CONFIRMED");
        assertThatThrownBy(() -> reviews.review(REVIEWER, id, HitStatus.CONFIRMED, " ", CONTEXT))
                .hasMessageContaining("note");
    }

    // -------------------------------------------------------------------- helpers

    private void loadLists(List<SanctionsEntry> entries) {
        sanctions.replaceEntries(new ListVersion(null, entries.get(0).listSource(), CLOCK.instant(), entries.size(),
                "x", ListVersion.Status.APPLIED, null), entries);
        listService().reloadIndex();
    }

    private SanctionsListService listService(SanctionsListSource... sources) {
        return new SanctionsListService(List.of(sources), sanctions, holder, auditTrail, CLOCK);
    }

    private static SanctionsListSource source(ListSource list, List<SanctionsEntry> entries, String sha) {
        return new SanctionsListSource() {
            @Override
            public ListSource source() {
                return list;
            }

            @Override
            public Snapshot fetch() {
                return new Snapshot(entries, sha);
            }
        };
    }

    private static List<SanctionsEntry> entries(ListSource source, int count) {
        List<SanctionsEntry> entries = new ArrayList<>();
        entries.add(new SanctionsEntry(source, "2674", EntryType.INDIVIDUAL, "HUSSEIN, Saddam",
                List.of("AL-TIKRITI, Saddam Hussein"), List.of()));
        IntStream.range(1, count).forEach(i -> entries.add(new SanctionsEntry(source, "E" + i, EntryType.ENTITY,
                "Trading House Number " + i, List.of(), List.of())));
        return entries;
    }

    private static final class FakeSanctions implements SanctionsRepository {
        final Map<ListSource, List<SanctionsEntry>> entries = new EnumMap<>(ListSource.class);
        final List<ListVersion> versions = new ArrayList<>();

        @Override
        public void replaceEntries(ListVersion version, List<SanctionsEntry> list) {
            entries.put(version.source(), List.copyOf(list));
            recordVersion(version);
        }

        @Override
        public void recordVersion(ListVersion v) {
            versions.add(new ListVersion((long) versions.size() + 1, v.source(), v.fetchedAt(), v.entryCount(),
                    v.sha256(), v.status(), v.message()));
        }

        @Override
        public int countEntries(ListSource source) {
            return entries.getOrDefault(source, List.of()).size();
        }

        @Override
        public Optional<ListVersion> latestVersion(ListSource source) {
            return versions.stream().filter(v -> v.source() == source).reduce((a, b) -> b);
        }

        @Override
        public Optional<ListVersion> lastApplied(ListSource source) {
            return versions.stream().filter(v -> v.source() == source && v.status() == ListVersion.Status.APPLIED)
                    .reduce((a, b) -> b);
        }

        @Override
        public long latestAppliedVersionId() {
            return versions.stream().filter(v -> v.status() == ListVersion.Status.APPLIED)
                    .mapToLong(ListVersion::id).max().orElse(0);
        }

        @Override
        public List<SanctionsEntry> loadAll() {
            return entries.values().stream().flatMap(List::stream).toList();
        }
    }

    private static final class FakeHits implements ScreeningHitRepository {
        final List<ScreeningHit> saved = new ArrayList<>();

        long add(String paymentReference) {
            saveAll(List.of(new ScreeningHit(null, 1, paymentReference, "Name", null, ListSource.OFAC_SDN, "1",
                    "NAME", java.math.BigDecimal.ONE, HitStatus.OPEN, null, null, null, CLOCK.instant())));
            return saved.size();
        }

        @Override
        public void saveAll(List<ScreeningHit> hits) {
            for (ScreeningHit h : hits) {
                saved.add(new ScreeningHit((long) saved.size() + 1, h.organizationId(), h.paymentReference(),
                        h.screenedName(), h.screenedCountry(), h.listSource(), h.listRef(), h.matchedName(),
                        h.score(), h.status(), null, null, null, h.createdAt()));
            }
        }

        @Override
        public Optional<ScreeningHit> find(long organizationId, long id) {
            return saved.stream().filter(h -> h.id() == id && h.organizationId() == organizationId).findFirst();
        }

        @Override
        public PageResult<ScreeningHit> search(long organizationId, HitStatus status, PageQuery page) {
            List<ScreeningHit> items = saved.stream().filter(h -> status == null || h.status() == status).toList();
            return new PageResult<>(items, 0, page.size(), items.size());
        }

        @Override
        public boolean decide(long organizationId, long id, HitStatus decision, String reviewer, String note,
                              Instant at) {
            int index = (int) id - 1;
            ScreeningHit h = saved.get(index);
            if (h.status() != HitStatus.OPEN) {
                return false;
            }
            saved.set(index, new ScreeningHit(h.id(), h.organizationId(), h.paymentReference(), h.screenedName(),
                    h.screenedCountry(), h.listSource(), h.listRef(), h.matchedName(), h.score(), decision, reviewer,
                    note, at, h.createdAt()));
            return true;
        }

        @Override
        public long countUnresolved(long organizationId, String paymentReference) {
            return saved.stream().filter(h -> h.paymentReference().equals(paymentReference)
                    && (h.status() == HitStatus.OPEN || h.status() == HitStatus.CONFIRMED)).count();
        }
    }

    private static final class FakePayments implements PaymentScreeningGateway {
        final List<String> calls = new ArrayList<>();

        @Override
        public PaymentOutcome confirmMatch(Actor actor, String paymentReference, RequestContext context) {
            calls.add("confirm:" + paymentReference);
            return new PaymentOutcome(true, "CONFIRMED_MATCH", "CANCELLED", "Payment moved from INITIATED to CANCELLED");
        }

        @Override
        public PaymentOutcome clear(Actor actor, String paymentReference, RequestContext context) {
            calls.add("clear:" + paymentReference);
            return new PaymentOutcome(true, "CLEAR", "AUTHORIZED", "Screening status cleared");
        }
    }
}
