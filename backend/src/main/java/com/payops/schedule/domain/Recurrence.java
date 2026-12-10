package com.payops.schedule.domain;

import com.payops.shared.domain.DomainException;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZoneId;

/**
 * When a schedule's occurrences fall: a calendar rule evaluated in {@link #zone()} at
 * {@link #timeOfDay()}, from {@link #startDate()} up to and including {@link #endDate()} (optional).
 * Fields a frequency does not use are null. Use {@link #of} to fill sensible defaults from the
 * start date (weekday, day of month, month).
 */
public record Recurrence(Frequency frequency, DayOfWeek dayOfWeek, Integer dayOfMonth, Month monthOfYear,
                         LocalDate startDate, LocalDate endDate, LocalTime timeOfDay, ZoneId zone) {

    public Recurrence {
        if (frequency == null || startDate == null || timeOfDay == null || zone == null) {
            throw invalid("Frequency, start date, time of day and time zone are required");
        }
        if (endDate != null && endDate.isBefore(startDate)) {
            throw invalid("The end date must not be before the start date");
        }
        timeOfDay = timeOfDay.withSecond(0).withNano(0);
        switch (frequency) {
            case ONCE, DAILY -> {
                dayOfWeek = null;
                dayOfMonth = null;
                monthOfYear = null;
            }
            case WEEKLY -> {
                if (dayOfWeek == null) {
                    throw invalid("A weekly schedule needs a day of the week");
                }
                dayOfMonth = null;
                monthOfYear = null;
            }
            case MONTHLY -> {
                checkDayOfMonth(dayOfMonth);
                dayOfWeek = null;
                monthOfYear = null;
            }
            case YEARLY -> {
                checkDayOfMonth(dayOfMonth);
                if (monthOfYear == null) {
                    throw invalid("A yearly schedule needs a month");
                }
                if (dayOfMonth > monthOfYear.maxLength()) {
                    throw invalid(monthOfYear + " has no day " + dayOfMonth);
                }
                dayOfWeek = null;
            }
            default -> throw invalid("Unsupported frequency " + frequency);
        }
        if (frequency == Frequency.ONCE) {
            endDate = null;
        }
    }

    /**
     * Builds a rule, defaulting the weekday, day of month and month to those of the start date
     * when the frequency needs them and they are not given.
     */
    public static Recurrence of(Frequency frequency, DayOfWeek dayOfWeek, Integer dayOfMonth, Month monthOfYear,
                                LocalDate startDate, LocalDate endDate, LocalTime timeOfDay, ZoneId zone) {
        if (startDate != null && frequency != null) {
            switch (frequency) {
                case WEEKLY -> dayOfWeek = dayOfWeek == null ? startDate.getDayOfWeek() : dayOfWeek;
                case MONTHLY -> dayOfMonth = dayOfMonth == null ? startDate.getDayOfMonth() : dayOfMonth;
                case YEARLY -> {
                    dayOfMonth = dayOfMonth == null ? startDate.getDayOfMonth() : dayOfMonth;
                    monthOfYear = monthOfYear == null ? startDate.getMonth() : monthOfYear;
                }
                default -> {
                }
            }
        }
        return new Recurrence(frequency, dayOfWeek, dayOfMonth, monthOfYear, startDate, endDate, timeOfDay, zone);
    }

    /** Parses an IANA zone id, rejecting unknown ones with a validation error. */
    public static ZoneId zone(String id) {
        if (id == null || id.isBlank()) {
            throw invalid("A time zone is required");
        }
        try {
            return ZoneId.of(id.trim());
        } catch (DateTimeException e) {
            throw invalid("Unknown time zone: " + id);
        }
    }

    private static void checkDayOfMonth(Integer day) {
        if (day == null || day < 1 || day > 31) {
            throw invalid("The day of the month must be between 1 and 31");
        }
    }

    private static DomainException invalid(String message) {
        return new DomainException("INVALID_SCHEDULE", message);
    }
}
