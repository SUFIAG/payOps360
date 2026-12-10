package com.payops.schedule.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.payment.domain.PaymentMethod;
import com.payops.schedule.application.port.input.ScheduleUseCase.CreateCommand;
import com.payops.schedule.application.port.input.ScheduleUseCase.RuleCommand;
import com.payops.schedule.application.port.output.ScheduleAlertPort;
import com.payops.schedule.application.port.output.ScheduleRepository;
import com.payops.schedule.application.port.output.ScheduledPaymentPort;
import com.payops.schedule.domain.Frequency;
import com.payops.schedule.domain.PaymentSchedule;
import com.payops.schedule.domain.PaymentTemplate;
import com.payops.schedule.domain.RunStatus;
import com.payops.schedule.domain.RunTrigger;
import com.payops.schedule.domain.ScheduleRun;
import com.payops.schedule.domain.ScheduleStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ScheduleServiceTest {

    private static final long ORG = 7L;
    private static final Actor USER = new Actor(11L, ORG, "ops@payops.test", "ADMIN");
    private static final RequestContext CTX = new RequestContext("10.0.0.1", "test");
    private static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");

    private final MutableClock clock = new MutableClock(Instant.parse("2027-01-01T00:00:00Z"));
    private final InMemorySchedules repo = new InMemorySchedules();
    private final FakePayments payments = new FakePayments();
    private final List<PaymentSchedule> alerts = new ArrayList<>();
    private final List<AuditEntry> audit = new ArrayList<>();
    private ScheduleService service;

    @BeforeEach
    void setUp() {
        AuditTrail trail = audit::add;
        ScheduleAlertPort alertPort = alerts::add;
        service = new ScheduleService(repo, payments, org -> RIYADH, alertPort, trail,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), new ScheduleSettings(3, 100, 1000),
                clock);
    }

    private PaymentSchedule daily(Integer max) {
        return service.create(USER, new CreateCommand("Supplier", new BigDecimal("250.50"), null,
                PaymentMethod.BANK_TRANSFER, "gw", "CUS-1", "Monthly supplies", "sa",
                new RuleCommand(Frequency.DAILY, null, null, null, LocalDate.of(2027, 1, 1), null, LocalTime.of(9, 0),
                        null), max), CTX);
    }

    @Test
    void createUsesTheOrganisationZoneAndAudits() {
        PaymentSchedule s = daily(null);
        assertThat(s.status()).isEqualTo(ScheduleStatus.ACTIVE);
        assertThat(s.recurrence().zone()).isEqualTo(RIYADH);
        assertThat(s.template().currency()).isEqualTo("SAR");
        assertThat(s.template().country()).isEqualTo("SA");
        assertThat(s.nextRunAt()).isEqualTo(Instant.parse("2027-01-01T06:00:00Z"));
        assertThat(audit).extracting(AuditEntry::action).containsExactly(AuditAction.SCHEDULE_CREATED);
    }

    @Test
    void createRejectsAnUnknownProvider() {
        payments.providers.clear();
        assertThatThrownBy(() -> daily(null)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).code()).isEqualTo("UNKNOWN_PROVIDER");
    }

    @Test
    void previewListsFiveOccurrencesOrFewerWithAMaximum() {
        RuleCommand rule = new RuleCommand(Frequency.MONTHLY, null, 31, null, LocalDate.of(2027, 1, 1), null,
                LocalTime.of(10, 30), "Asia/Riyadh");
        assertThat(service.preview(ORG, rule, null).occurrences()).hasSize(5)
                .element(1).isEqualTo(Instant.parse("2027-02-28T07:30:00Z"));
        assertThat(service.preview(ORG, rule, 2).occurrences()).hasSize(2);
    }

    @Test
    void runnerCreatesTheDuePaymentOnceAndMovesOn() {
        PaymentSchedule s = daily(null);
        clock.set(Instant.parse("2027-01-01T06:00:30Z"));

        assertThat(service.runDue()).isEqualTo(1);
        assertThat(service.runDue()).isZero();

        assertThat(payments.created).hasSize(1);
        assertThat(payments.created.keySet()).containsExactly("sched-" + s.id() + "-"
                + Instant.parse("2027-01-01T06:00:00Z").getEpochSecond());
        List<ScheduleRun> runs = repo.runsOf(s.id());
        assertThat(runs).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo(RunStatus.SUCCEEDED);
            assertThat(r.paymentReference()).isNotNull();
        });
        PaymentSchedule after = repo.findById(ORG, s.id()).orElseThrow();
        assertThat(after.nextRunAt()).isEqualTo(Instant.parse("2027-01-02T06:00:00Z"));
        assertThat(after.occurrencesRun()).isEqualTo(1);
        assertThat(payments.actors).allMatch(Actor::isSystem)
                .allMatch(a -> a.organizationId() == ORG && a.email().contains("ops@payops.test"));
        assertThat(audit).extracting(AuditEntry::action).contains(AuditAction.SCHEDULE_RUN);
    }

    @Test
    void afterDowntimeOnlyTheLatestMissedOccurrenceRunsAndOlderOnesAreSkipped() {
        PaymentSchedule s = daily(null);
        clock.set(Instant.parse("2027-01-04T07:00:00Z")); // missed 1, 2, 3 and 4 January

        service.runDue();

        assertThat(payments.created).hasSize(1);
        List<ScheduleRun> runs = repo.runsOf(s.id());
        assertThat(runs).filteredOn(r -> r.status() == RunStatus.SKIPPED).hasSize(3);
        assertThat(runs).filteredOn(r -> r.status() == RunStatus.SUCCEEDED).singleElement()
                .extracting(ScheduleRun::occurrenceAt).isEqualTo(Instant.parse("2027-01-04T06:00:00Z"));
        PaymentSchedule after = repo.findById(ORG, s.id()).orElseThrow();
        assertThat(after.nextRunAt()).isEqualTo(Instant.parse("2027-01-05T06:00:00Z"));
        assertThat(after.occurrencesRun()).isEqualTo(1);
    }

    @Test
    void anOccurrenceThatAlreadyHasARunIsNeverPaidAgain() {
        PaymentSchedule s = daily(null);
        Instant first = s.nextRunAt();
        repo.insertRunIfAbsent(new ScheduleRun(null, ORG, s.id(), first, RunStatus.SUCCEEDED, RunTrigger.SCHEDULED,
                "PAY-EARLIER", null, first, first));
        clock.set(first.plusSeconds(10));

        service.runDue();

        assertThat(payments.created).isEmpty();
        assertThat(repo.findById(ORG, s.id()).orElseThrow().nextRunAt()).isEqualTo(first.plusSeconds(86_400));
    }

    @Test
    void aLostRunnerTransactionReplaysTheSamePaymentThroughTheIdempotencyKey() {
        PaymentSchedule s = daily(null);
        clock.set(s.nextRunAt().plusSeconds(5));
        service.runDue();
        String reference = repo.runsOf(s.id()).get(0).paymentReference();

        // Simulate the runner's transaction rolling back after the payment committed.
        repo.reset(s);
        service.runDue();

        assertThat(payments.created).hasSize(1);
        assertThat(payments.calls).isEqualTo(2);
        assertThat(repo.runsOf(s.id())).singleElement().extracting(ScheduleRun::paymentReference).isEqualTo(reference);
    }

    @Test
    void threeFailuresInARowPauseTheScheduleAndRaiseAnAlert() {
        PaymentSchedule s = daily(null);
        payments.reject = true;
        for (int day = 1; day <= 3; day++) {
            clock.set(Instant.parse("2027-01-0" + day + "T06:00:01Z"));
            service.runDue();
        }
        PaymentSchedule after = repo.findById(ORG, s.id()).orElseThrow();
        assertThat(after.status()).isEqualTo(ScheduleStatus.PAUSED);
        assertThat(after.consecutiveFailures()).isEqualTo(3);
        assertThat(repo.runsOf(s.id())).hasSize(3).allMatch(r -> r.status() == RunStatus.FAILED)
                .allMatch(r -> r.error().contains("PROVIDER_INACTIVE"));
        assertThat(alerts).singleElement().extracting(PaymentSchedule::id).isEqualTo(s.id());
        assertThat(audit).filteredOn(e -> e.action() == AuditAction.SCHEDULE_CHANGED)
                .singleElement().satisfies(e -> assertThat(e.details()).containsEntry("reason", "AUTO_PAUSED"));

        // Paused schedules are not picked up.
        clock.set(Instant.parse("2027-01-04T06:00:01Z"));
        assertThat(service.runDue()).isZero();
    }

    @Test
    void runNowExecutesTheNextOccurrenceAheadOfTime() {
        PaymentSchedule s = daily(2);
        ScheduleRun run = service.runNow(USER, s.id(), CTX);
        assertThat(run.trigger()).isEqualTo(RunTrigger.MANUAL);
        assertThat(run.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run.occurrenceAt()).isEqualTo(s.nextRunAt());

        service.runNow(USER, s.id(), CTX);
        PaymentSchedule done = repo.findById(ORG, s.id()).orElseThrow();
        assertThat(done.status()).isEqualTo(ScheduleStatus.COMPLETED);
        assertThatThrownBy(() -> service.runNow(USER, s.id(), CTX)).isInstanceOf(ConflictException.class);
    }

    @Test
    void lifecycleTransitionsAreAudited() {
        PaymentSchedule s = daily(null);
        assertThat(service.pause(USER, s.id(), "Supplier on hold", CTX).status()).isEqualTo(ScheduleStatus.PAUSED);
        assertThatThrownBy(() -> service.pause(USER, s.id(), null, CTX)).isInstanceOf(ConflictException.class);
        assertThat(service.resume(USER, s.id(), CTX).status()).isEqualTo(ScheduleStatus.ACTIVE);
        PaymentSchedule cancelled = service.cancel(USER, s.id(), CTX);
        assertThat(cancelled.status()).isEqualTo(ScheduleStatus.CANCELLED);
        assertThat(cancelled.nextRunAt()).isNull();
        assertThat(audit).filteredOn(e -> e.action() == AuditAction.SCHEDULE_CHANGED).hasSize(3);
    }

    @Test
    void otherTenantsCannotSeeOrChangeASchedule() {
        PaymentSchedule s = daily(null);
        Actor stranger = new Actor(99L, 8L, "x@other.test", "ADMIN");
        assertThatThrownBy(() -> service.get(8L, s.id())).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.pause(stranger, s.id(), null, CTX)).isInstanceOf(DomainException.class);
    }

    // ------------------------------------------------------------------ fakes

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static final class FakePayments implements ScheduledPaymentPort {
        final List<String> providers = new ArrayList<>(List.of("gw"));
        final Map<String, String> created = new LinkedHashMap<>();
        final List<Actor> actors = new ArrayList<>();
        boolean reject;
        int calls;

        @Override
        public boolean providerExists(long organizationId, String providerCode) {
            return providers.contains(providerCode);
        }

        @Override
        public String create(Actor actor, String idempotencyKey, String merchantReference, PaymentTemplate template) {
            calls++;
            actors.add(actor);
            if (reject) {
                throw new PaymentRejected("PROVIDER_INACTIVE: Provider 'gw' is not active", null);
            }
            return created.computeIfAbsent(idempotencyKey, k -> "PAY-" + (created.size() + 1));
        }
    }

    static final class InMemorySchedules implements ScheduleRepository {
        private final Map<Long, PaymentSchedule> rows = new HashMap<>();
        private final List<ScheduleRun> runs = new ArrayList<>();
        private final AtomicLong ids = new AtomicLong();

        List<ScheduleRun> runsOf(long scheduleId) {
            return runs.stream().filter(r -> r.scheduleId() == scheduleId)
                    .sorted(Comparator.comparing(ScheduleRun::occurrenceAt)).toList();
        }

        void reset(PaymentSchedule original) {
            runs.removeIf(r -> r.scheduleId() == original.id());
            rows.put(original.id(), original);
        }

        @Override
        public PaymentSchedule insert(PaymentSchedule schedule) {
            PaymentSchedule saved = schedule.withId(ids.incrementAndGet());
            rows.put(saved.id(), saved);
            return saved;
        }

        @Override
        public PaymentSchedule update(PaymentSchedule s) {
            PaymentSchedule saved = new PaymentSchedule(s.id(), s.organizationId(), s.name(), s.template(),
                    s.recurrence(), s.maxOccurrences(), s.status(), s.nextRunAt(), s.lastRunAt(), s.occurrencesRun(),
                    s.consecutiveFailures(), s.pauseReason(), s.createdBy(), s.createdByEmail(), s.createdAt(),
                    s.updatedAt(), s.version() + 1);
            rows.put(s.id(), saved);
            return saved;
        }

        @Override
        public Optional<PaymentSchedule> findById(long organizationId, long id) {
            return Optional.ofNullable(rows.get(id)).filter(s -> s.organizationId() == organizationId);
        }

        @Override
        public Optional<PaymentSchedule> lockById(long organizationId, long id) {
            return findById(organizationId, id);
        }

        @Override
        public Optional<PaymentSchedule> claimDue(Instant now) {
            return rows.values().stream()
                    .filter(s -> s.status() == ScheduleStatus.ACTIVE && s.nextRunAt() != null
                            && !s.nextRunAt().isAfter(now))
                    .min(Comparator.comparing(PaymentSchedule::nextRunAt));
        }

        @Override
        public PageResult<PaymentSchedule> search(long organizationId, ScheduleStatus status, PageQuery page) {
            List<PaymentSchedule> items = rows.values().stream().filter(s -> s.organizationId() == organizationId)
                    .filter(s -> status == null || s.status() == status).toList();
            return new PageResult<>(items, page.page(), page.size(), items.size());
        }

        @Override
        public Optional<ScheduleRun> insertRunIfAbsent(ScheduleRun run) {
            boolean exists = runs.stream().anyMatch(r -> r.scheduleId() == run.scheduleId()
                    && r.occurrenceAt().equals(run.occurrenceAt()));
            if (exists) {
                return Optional.empty();
            }
            ScheduleRun saved = new ScheduleRun(ids.incrementAndGet(), run.organizationId(), run.scheduleId(),
                    run.occurrenceAt(), run.status(), run.trigger(), run.paymentReference(), run.error(),
                    run.createdAt(), run.finishedAt());
            runs.add(saved);
            return Optional.of(saved);
        }

        @Override
        public ScheduleRun updateRun(ScheduleRun run) {
            runs.removeIf(r -> r.id().equals(run.id()));
            runs.add(run);
            return run;
        }

        @Override
        public PageResult<ScheduleRun> runs(long organizationId, long scheduleId, PageQuery page) {
            List<ScheduleRun> items = runsOf(scheduleId);
            return new PageResult<>(items, page.page(), page.size(), items.size());
        }
    }
}
