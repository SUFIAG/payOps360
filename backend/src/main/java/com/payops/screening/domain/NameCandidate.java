package com.payops.screening.domain;

/**
 * A list entry that resembles a screened name.
 *
 * @param matchedName the entry name (primary or alias) that scored best
 * @param score       similarity between 0 and 1
 */
public record NameCandidate(SanctionsEntry entry, String matchedName, double score) {
}
