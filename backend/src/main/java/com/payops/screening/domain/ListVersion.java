package com.payops.screening.domain;

import java.time.Instant;

/**
 * One refresh attempt of a sanctions list.
 *
 * @param sha256  digest of the downloaded file(s); null when the download failed
 * @param message human-readable reason for a rejected or failed refresh
 */
public record ListVersion(Long id, ListSource source, Instant fetchedAt, int entryCount, String sha256,
                          Status status, String message) {

    /** Share of the previous entries a new download must keep to be applied. */
    public static final double MIN_RETAINED_SHARE = 0.5;

    public enum Status {
        /** Entries were replaced by this download. */
        APPLIED,
        /** The download was identical to the applied one; nothing changed. */
        UNCHANGED,
        /** Sanity guard: the download had too few entries compared with the applied list. */
        REJECTED,
        /** Download or parsing failed. */
        FAILED
    }

    /**
     * True when replacing {@code previous} entries by {@code next} would lose more than half of
     * the list, or empty it. Such a drop almost always means a truncated or changed file format.
     */
    public static boolean shrinksTooMuch(int previous, int next) {
        return next == 0 || (previous > 0 && next < previous * MIN_RETAINED_SHARE);
    }
}
