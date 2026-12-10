package com.payops.schedule.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Computes the instants at which a {@link Recurrence} fires.
 * <ul>
 *     <li>Dates are generated in the rule's zone, then combined with the time of day. A local time
 *         that does not exist (a DST gap) moves forward by the gap; an ambiguous one (DST overlap)
 *         uses the earlier offset. Zones without DST, such as Asia/Riyadh, are unaffected.</li>
 *     <li>Monthly rules on days 29-31 fall on the last day of shorter months (31st, then 30 April,
 *         28 or 29 February) and return to the chosen day in longer months.</li>
 *     <li>Yearly rules on 29 February fall on 28 February in common years.</li>
 * </ul>
 * A maximum occurrence count is a property of the schedule, not of the rule: callers pass the
 * number still allowed.
 */
public final class OccurrenceCalculator {

    private OccurrenceCalculator() {
    }

    /** The first occurrence strictly after {@code after} ({@code null}: the very first), if any. */
    public static Optional<Instant> nextAfter(Recurrence rule, Instant after) {
        LocalDate date = firstDateOnOrAfter(rule, floor(rule, after));
        while (date != null && (rule.endDate() == null || !date.isAfter(rule.endDate()))) {
            Instant at = ZonedDateTime.of(date, rule.timeOfDay(), rule.zone()).toInstant();
            if (after == null || at.isAfter(after)) {
                return Optional.of(at);
            }
            date = nextDate(rule, date);
        }
        return Optional.empty();
    }

    /** Up to {@code count} occurrences strictly after {@code after}, in order. */
    public static List<Instant> upcoming(Recurrence rule, Instant after, int count) {
        List<Instant> result = new ArrayList<>();
        Instant cursor = after;
        while (result.size() < count) {
            Optional<Instant> next = nextAfter(rule, cursor);
            if (next.isEmpty()) {
                break;
            }
            result.add(next.get());
            cursor = next.get();
        }
        return result;
    }

    /** Occurrences in ({@code fromExclusive}, {@code toInclusive}], at most {@code limit}, in order. */
    public static List<Instant> between(Recurrence rule, Instant fromExclusive, Instant toInclusive, int limit) {
        List<Instant> result = new ArrayList<>();
        Instant cursor = fromExclusive;
        while (result.size() < limit) {
            Optional<Instant> next = nextAfter(rule, cursor);
            if (next.isEmpty() || next.get().isAfter(toInclusive)) {
                break;
            }
            result.add(next.get());
            cursor = next.get();
        }
        return result;
    }

    /**
     * The earliest date worth examining: the start date, or the day before {@code after} in the
     * rule's zone (a DST shift can move an occurrence across midnight by at most a few hours).
     */
    private static LocalDate floor(Recurrence rule, Instant after) {
        if (after == null) {
            return rule.startDate();
        }
        LocalDate candidate = after.atZone(rule.zone()).toLocalDate().minusDays(1);
        return candidate.isAfter(rule.startDate()) ? candidate : rule.startDate();
    }

    private static LocalDate firstDateOnOrAfter(Recurrence rule, LocalDate floor) {
        return switch (rule.frequency()) {
            case ONCE -> floor.equals(rule.startDate()) ? rule.startDate() : null;
            case DAILY -> floor;
            case WEEKLY -> floor.with(TemporalAdjusters.nextOrSame(rule.dayOfWeek()));
            case MONTHLY -> {
                LocalDate inMonth = monthly(YearMonth.from(floor), rule.dayOfMonth());
                yield inMonth.isBefore(floor) ? monthly(YearMonth.from(floor).plusMonths(1), rule.dayOfMonth()) : inMonth;
            }
            case YEARLY -> {
                LocalDate inYear = yearly(floor.getYear(), rule);
                yield inYear.isBefore(floor) ? yearly(floor.getYear() + 1, rule) : inYear;
            }
        };
    }

    private static LocalDate nextDate(Recurrence rule, LocalDate date) {
        return switch (rule.frequency()) {
            case ONCE -> null;
            case DAILY -> date.plusDays(1);
            case WEEKLY -> date.plusWeeks(1);
            case MONTHLY -> monthly(YearMonth.from(date).plusMonths(1), rule.dayOfMonth());
            case YEARLY -> yearly(date.getYear() + 1, rule);
        };
    }

    private static LocalDate monthly(YearMonth month, int day) {
        return month.atDay(Math.min(day, month.lengthOfMonth()));
    }

    private static LocalDate yearly(int year, Recurrence rule) {
        YearMonth month = Year.of(year).atMonth(rule.monthOfYear());
        return month.atDay(Math.min(rule.dayOfMonth(), month.lengthOfMonth()));
    }
}
