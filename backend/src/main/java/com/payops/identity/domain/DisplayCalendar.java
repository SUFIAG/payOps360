package com.payops.identity.domain;

/**
 * Calendar used to display dates. Storage is always UTC instants; this only changes rendering.
 */
public enum DisplayCalendar {
    GREGORIAN,
    /** Umm al-Qura, the official Hijri calendar of Saudi Arabia. */
    HIJRI
}
