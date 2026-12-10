package com.payops.screening.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.screening.application.port.input.ScreeningUseCase;
import com.payops.screening.application.port.output.ScreeningHitRepository;
import com.payops.screening.domain.HitStatus;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.NameCandidate;
import com.payops.screening.domain.SanctionsIndex;
import com.payops.screening.domain.ScreeningHit;
import com.payops.screening.domain.ScreeningStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Counterparty screening. Matching runs in memory; only hits touch the database, inside the
 * caller's transaction, so hits and the payment that caused them commit or roll back together.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScreeningService implements ScreeningUseCase {

    /** Hits stored per screened name; more add noise, not information. */
    static final int MAX_HITS = 5;
    /** Lower bound for the candidates shown by an ad-hoc check. */
    static final double CHECK_FLOOR = 0.70;
    private static final int CHECK_LIMIT = 5;
    private static final int MAX_NAME = 140;

    private final SanctionsIndexHolder indexHolder;
    private final ScreeningHitRepository hits;
    private final AuditTrail auditTrail;
    private final ScreeningSettings settings;
    private final Clock clock;

    @Override
    public ScreeningResult screen(long organizationId, String paymentReference, String counterpartyName,
                                  String country) {
        String name = blankToNull(counterpartyName);
        String countryCode = blankToNull(country) == null ? null : country.trim().toUpperCase(Locale.ROOT);
        if (name == null && countryCode == null) {
            return new ScreeningResult(ScreeningStatus.NOT_SCREENED, List.of());
        }
        List<Match> matches = new ArrayList<>();
        boolean namesScreened = false;
        try {
            if (countryCode != null && settings.highRiskCountries().contains(countryCode)) {
                matches.add(new Match(ListSource.COUNTRY, countryCode, countryCode, 1.0));
            }
            if (name != null) {
                SanctionsIndex index = indexHolder.index();
                if (!index.isEmpty()) {
                    for (NameCandidate c : index.search(name, settings.matchThreshold(), MAX_HITS)) {
                        matches.add(new Match(c.entry().listSource(), c.entry().listRef(), c.matchedName(), c.score()));
                    }
                    namesScreened = true;
                }
            }
        } catch (RuntimeException e) {
            log.error("Sanctions screening failed for payment {}; it is marked NOT_SCREENED", paymentReference, e);
            return new ScreeningResult(ScreeningStatus.NOT_SCREENED, List.of());
        }

        ScreeningStatus status;
        if (!matches.isEmpty()) {
            status = ScreeningStatus.POTENTIAL_MATCH;
        } else if (name != null && !namesScreened) {
            log.warn("No sanctions list is loaded; payment {} could not be name-screened", paymentReference);
            status = ScreeningStatus.NOT_SCREENED;
        } else {
            status = ScreeningStatus.CLEAR;
        }
        if (!matches.isEmpty()) {
            recordHits(organizationId, paymentReference, name, countryCode, matches);
        }
        return new ScreeningResult(status, matches);
    }

    @Override
    public CheckResult check(String name, String country) {
        String countryCode = blankToNull(country) == null ? null : country.trim().toUpperCase(Locale.ROOT);
        boolean countryHighRisk = countryCode != null && settings.highRiskCountries().contains(countryCode);
        SanctionsIndex index = indexHolder.index();
        double threshold = settings.matchThreshold();
        List<Candidate> candidates = blankToNull(name) == null ? List.of()
                : index.search(name, Math.min(CHECK_FLOOR, threshold), CHECK_LIMIT).stream()
                .map(c -> new Candidate(c.entry().listSource(), c.entry().listRef(), c.entry().entryType(),
                        c.entry().primaryName(), c.matchedName(), c.entry().countries(), round(c.score()),
                        c.score() >= threshold))
                .toList();
        boolean nameHit = candidates.stream().anyMatch(Candidate::aboveThreshold);
        ScreeningStatus status = nameHit || countryHighRisk ? ScreeningStatus.POTENTIAL_MATCH
                : blankToNull(name) != null && index.isEmpty() ? ScreeningStatus.NOT_SCREENED : ScreeningStatus.CLEAR;
        return new CheckResult(status, threshold, countryHighRisk, !index.isEmpty(), candidates);
    }

    private void recordHits(long organizationId, String paymentReference, String name, String country,
                            List<Match> matches) {
        Instant now = clock.instant();
        String storedName = name == null ? null : name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name;
        hits.saveAll(matches.stream().map(m -> new ScreeningHit(null, organizationId, paymentReference, storedName,
                country, m.listSource(), m.listRef(), m.matchedName(), BigDecimal.valueOf(round(m.score())),
                HitStatus.OPEN, null, null, null, now)).toList());
        Map<String, String> details = new LinkedHashMap<>();
        details.put("hits", String.valueOf(matches.size()));
        details.put("topScore", String.valueOf(round(matches.stream().mapToDouble(Match::score).max().orElse(0))));
        details.put("sources", matches.stream().map(m -> m.listSource().name()).distinct()
                .collect(Collectors.joining(",")));
        auditTrail.record(new AuditEntry(organizationId, null, "system", AuditAction.SCREENING_HIT, "PAYMENT",
                paymentReference, AuditOutcome.SUCCESS, null, null, details, now));
    }

    static double round(double score) {
        return BigDecimal.valueOf(score).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
