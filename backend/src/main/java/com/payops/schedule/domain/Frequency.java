package com.payops.schedule.domain;

/** How often a schedule repeats. */
public enum Frequency {
    /** A single payment on the start date. */
    ONCE,
    DAILY,
    /** Every week on {@code dayOfWeek}. */
    WEEKLY,
    /** Every month on {@code dayOfMonth}, clamped to the last day of shorter months. */
    MONTHLY,
    /** Every year on {@code monthOfYear}/{@code dayOfMonth}; 29 February falls on the 28th in common years. */
    YEARLY
}
