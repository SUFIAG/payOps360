package com.payops.schedule.domain;

import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OccurrenceCalculatorTest {

    private static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");
    private static final LocalTime NINE = LocalTime.of(9, 0);

    private static Recurrence rule(Frequency f, LocalDate start, LocalDate end, ZoneId zone) {
        return Recurrence.of(f, null, null, null, start, end, NINE, zone);
    }

    private static List<LocalDate> dates(List<Instant> instants, ZoneId zone) {
        return instants.stream().map(i -> i.atZone(zone).toLocalDate()).toList();
    }

    @Test
    void monthlyOnThe31stFallsOnTheLastDayOfShorterMonthsAndReturnsTo31() {
        Recurrence r = Recurrence.of(Frequency.MONTHLY, null, 31, null, LocalDate.of(2027, 1, 1), null, NINE, RIYADH);
        List<Instant> next = OccurrenceCalculator.upcoming(r, null, 5);
        assertThat(dates(next, RIYADH)).containsExactly(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 28),
                LocalDate.of(2027, 3, 31), LocalDate.of(2027, 4, 30), LocalDate.of(2027, 5, 31));
    }

    @Test
    void monthlyClampsTo29FebruaryInLeapYears() {
        Recurrence r = Recurrence.of(Frequency.MONTHLY, null, 30, null, LocalDate.of(2028, 1, 15), null, NINE, RIYADH);
        assertThat(dates(OccurrenceCalculator.upcoming(r, null, 3), RIYADH))
                .containsExactly(LocalDate.of(2028, 1, 30), LocalDate.of(2028, 2, 29), LocalDate.of(2028, 3, 30));
    }

    @Test
    void monthlyDefaultsToTheStartDayAndSkipsADayBeforeTheStart() {
        Recurrence r = rule(Frequency.MONTHLY, LocalDate.of(2027, 3, 20), null, RIYADH);
        assertThat(r.dayOfMonth()).isEqualTo(20);
        Recurrence early = Recurrence.of(Frequency.MONTHLY, null, 5, null, LocalDate.of(2027, 3, 20), null, NINE, RIYADH);
        assertThat(dates(OccurrenceCalculator.upcoming(early, null, 2), RIYADH))
                .containsExactly(LocalDate.of(2027, 4, 5), LocalDate.of(2027, 5, 5));
    }

    @Test
    void yearlyOn29FebruaryFallsOn28thInCommonYears() {
        Recurrence r = rule(Frequency.YEARLY, LocalDate.of(2028, 2, 29), null, RIYADH);
        assertThat(dates(OccurrenceCalculator.upcoming(r, null, 5), RIYADH)).containsExactly(
                LocalDate.of(2028, 2, 29), LocalDate.of(2029, 2, 28), LocalDate.of(2030, 2, 28),
                LocalDate.of(2031, 2, 28), LocalDate.of(2032, 2, 29));
    }

    @Test
    void yearlyRejectsADayTheMonthNeverHas() {
        assertThatThrownBy(() -> Recurrence.of(Frequency.YEARLY, null, 31, Month.APRIL, LocalDate.of(2027, 1, 1), null,
                NINE, RIYADH)).isInstanceOf(DomainException.class);
    }

    @Test
    void weeklyStartsOnTheFirstMatchingWeekday() {
        // 2027-01-01 is a Friday; the first Sunday on or after it is 3 January.
        Recurrence r = Recurrence.of(Frequency.WEEKLY, DayOfWeek.SUNDAY, null, null, LocalDate.of(2027, 1, 1), null,
                NINE, RIYADH);
        assertThat(dates(OccurrenceCalculator.upcoming(r, null, 3), RIYADH))
                .containsExactly(LocalDate.of(2027, 1, 3), LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 17));
    }

    @Test
    void timeOfDayIsLocalToTheZone() {
        Recurrence r = rule(Frequency.DAILY, LocalDate.of(2027, 6, 1), null, RIYADH);
        // 09:00 in Riyadh (UTC+3, no DST) is 06:00 UTC all year.
        assertThat(OccurrenceCalculator.nextAfter(r, null)).contains(Instant.parse("2027-06-01T06:00:00Z"));
        Recurrence winter = rule(Frequency.DAILY, LocalDate.of(2027, 12, 1), null, RIYADH);
        assertThat(OccurrenceCalculator.nextAfter(winter, null)).contains(Instant.parse("2027-12-01T06:00:00Z"));
    }

    @Test
    void zonesWithDstKeepTheLocalTimeAcrossTheChange() {
        ZoneId london = ZoneId.of("Europe/London");
        // UK clocks go forward on 28 March 2027.
        Recurrence r = rule(Frequency.DAILY, LocalDate.of(2027, 3, 27), null, london);
        List<Instant> next = OccurrenceCalculator.upcoming(r, null, 2);
        assertThat(next).containsExactly(Instant.parse("2027-03-27T09:00:00Z"), Instant.parse("2027-03-28T08:00:00Z"));
        assertThat(next).allMatch(i -> i.atZone(london).toLocalTime().equals(NINE));
    }

    @Test
    void aLocalTimeInsideADstGapMovesForward() {
        ZoneId newYork = ZoneId.of("America/New_York");
        // 02:30 does not exist on 14 March 2027 in New York (02:00 -> 03:00).
        Recurrence r = Recurrence.of(Frequency.ONCE, null, null, null, LocalDate.of(2027, 3, 14), null,
                LocalTime.of(2, 30), newYork);
        Instant at = OccurrenceCalculator.nextAfter(r, null).orElseThrow();
        assertThat(at.atZone(newYork).toLocalTime()).isEqualTo(LocalTime.of(3, 30));
    }

    @Test
    void endDateIsInclusive() {
        Recurrence r = rule(Frequency.DAILY, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 3), RIYADH);
        assertThat(dates(OccurrenceCalculator.upcoming(r, null, 10), RIYADH))
                .containsExactly(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 3));
    }

    @Test
    void onceHasExactlyOneOccurrence() {
        Recurrence r = rule(Frequency.ONCE, LocalDate.of(2027, 1, 1), null, RIYADH);
        List<Instant> all = OccurrenceCalculator.upcoming(r, null, 5);
        assertThat(all).hasSize(1);
        assertThat(OccurrenceCalculator.nextAfter(r, all.get(0))).isEmpty();
    }

    @Test
    void nextAfterIsStrictlyAfterAndWorksFromAnyInstant() {
        Recurrence r = rule(Frequency.DAILY, LocalDate.of(2027, 1, 1), null, RIYADH);
        Instant first = Instant.parse("2027-01-01T06:00:00Z");
        assertThat(OccurrenceCalculator.nextAfter(r, first)).contains(Instant.parse("2027-01-02T06:00:00Z"));
        assertThat(OccurrenceCalculator.nextAfter(r, Instant.parse("2027-05-10T05:59:00Z")))
                .contains(Instant.parse("2027-05-10T06:00:00Z"));
        assertThat(OccurrenceCalculator.nextAfter(r, Instant.parse("2020-01-01T00:00:00Z"))).contains(first);
    }

    @Test
    void betweenListsMissedOccurrencesUpToALimit() {
        Recurrence r = rule(Frequency.DAILY, LocalDate.of(2027, 1, 1), null, RIYADH);
        List<Instant> missed = OccurrenceCalculator.between(r, Instant.parse("2027-01-01T06:00:00Z"),
                Instant.parse("2027-01-04T07:00:00Z"), 100);
        assertThat(dates(missed, RIYADH))
                .containsExactly(LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 3), LocalDate.of(2027, 1, 4));
        assertThat(OccurrenceCalculator.between(r, Instant.parse("2027-01-01T06:00:00Z"),
                Instant.parse("2027-01-04T07:00:00Z"), 2)).hasSize(2);
    }

    @Test
    void maxOccurrencesLimitsTheScheduleAndCompletesIt() {
        Instant now = ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, RIYADH).toInstant();
        Recurrence r = rule(Frequency.DAILY, LocalDate.of(2027, 1, 1), null, RIYADH);
        PaymentSchedule s = PaymentSchedule.create(1L, "Rent", template(), r, 3, 5L, "a@b.test", now);
        assertThat(s.upcoming()).hasSize(3);
        for (int i = 0; i < 3; i++) {
            assertThat(s.status()).isEqualTo(ScheduleStatus.ACTIVE);
            s = s.recordRun(s.nextRunAt(), true, null, 3, now);
        }
        assertThat(s.status()).isEqualTo(ScheduleStatus.COMPLETED);
        assertThat(s.nextRunAt()).isNull();
        assertThat(s.occurrencesRun()).isEqualTo(3);
    }

    @Test
    void endBeforeStartIsRejected() {
        assertThatThrownBy(() -> rule(Frequency.DAILY, LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 1), RIYADH))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void aScheduleWithNoFutureOccurrenceCannotBeCreated() {
        Recurrence past = rule(Frequency.ONCE, LocalDate.of(2026, 1, 1), null, RIYADH);
        assertThatThrownBy(() -> PaymentSchedule.create(1L, "Old", template(), past, null, 5L, "a@b.test",
                Instant.parse("2026-12-09T00:00:00Z")))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).code()).isEqualTo("SCHEDULE_HAS_NO_OCCURRENCES");
    }

    @Test
    void consecutiveFailuresPauseTheScheduleAndResumeResetsTheStreak() {
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        Recurrence r = rule(Frequency.DAILY, LocalDate.of(2027, 1, 1), null, RIYADH);
        PaymentSchedule s = PaymentSchedule.create(1L, "Rent", template(), r, null, 5L, "a@b.test", now);
        s = s.recordRun(s.nextRunAt(), false, "boom", 3, now);
        s = s.recordRun(s.nextRunAt(), false, "boom", 3, now);
        assertThat(s.status()).isEqualTo(ScheduleStatus.ACTIVE);
        s = s.recordRun(s.nextRunAt(), false, "boom", 3, now);
        assertThat(s.status()).isEqualTo(ScheduleStatus.PAUSED);
        assertThat(s.pauseReason()).contains("3 consecutive").contains("boom");

        Instant later = Instant.parse("2027-02-10T12:00:00Z");
        PaymentSchedule resumed = s.resume(later);
        assertThat(resumed.status()).isEqualTo(ScheduleStatus.ACTIVE);
        assertThat(resumed.consecutiveFailures()).isZero();
        assertThat(resumed.nextRunAt()).isEqualTo(Instant.parse("2027-02-11T06:00:00Z"));
    }

    static PaymentTemplate template() {
        return new PaymentTemplate(new java.math.BigDecimal("100"), "SAR",
                com.payops.payment.domain.PaymentMethod.BANK_TRANSFER, "gw", "CUS-1", null, "SA");
    }
}
