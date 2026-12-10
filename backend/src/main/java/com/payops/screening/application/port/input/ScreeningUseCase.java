package com.payops.screening.application.port.input;

import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.ScreeningStatus;

import java.util.List;

/**
 * Screens payment counterparties against the loaded sanctions lists and the configured
 * high-risk countries.
 */
public interface ScreeningUseCase {

    /**
     * Screens the counterparty of a new payment. Potential matches are stored as OPEN hits for
     * compliance review and audited. Never throws for internal problems: when the lists are not
     * loaded or matching fails, the result is NOT_SCREENED (a country hit still counts).
     * A database failure while storing hits propagates, so a flagged payment never lacks its hits.
     */
    ScreeningResult screen(long organizationId, String paymentReference, String counterpartyName, String country);

    /** Ad-hoc lookup: the best five candidates for a name, without storing anything. */
    CheckResult check(String name, String country);

    record ScreeningResult(ScreeningStatus status, List<Match> matches) {

        public ScreeningResult {
            matches = matches == null ? List.of() : List.copyOf(matches);
        }

        public boolean hit() {
            return !matches.isEmpty();
        }
    }

    record Match(ListSource listSource, String listRef, String matchedName, double score) {
    }

    /**
     * @param listsLoaded false when no sanctions list is loaded, so names could not be screened
     */
    record CheckResult(ScreeningStatus status, double threshold, boolean countryHighRisk, boolean listsLoaded,
                       List<Candidate> candidates) {
    }

    record Candidate(ListSource listSource, String listRef, EntryType entryType, String primaryName,
                     String matchedName, List<String> countries, double score, boolean aboveThreshold) {
    }
}
