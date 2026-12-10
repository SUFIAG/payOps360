package com.payops.kyc.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Risk rating of a customer from screening and data completeness.
 * <ul>
 *     <li>HIGH: possible sanctions match, possible PEP, or a high-risk country.</li>
 *     <li>MEDIUM: could not be screened (no list loaded) or identity data is incomplete.</li>
 *     <li>LOW: otherwise.</li>
 * </ul>
 */
public record RiskAssessment(RiskLevel level, List<String> reasons, boolean pepMatch, boolean sanctionsMatch,
                             String detail) {

    public static RiskAssessment of(PartyType type, String country, boolean hasDateOfBirth, boolean hasRegistrationNo,
                                    boolean listsLoaded, boolean countryHighRisk, List<String> sanctionsMatches,
                                    List<String> pepMatches) {
        List<String> reasons = new ArrayList<>();
        if (!sanctionsMatches.isEmpty()) {
            reasons.add("SANCTIONS_MATCH");
        }
        if (!pepMatches.isEmpty()) {
            reasons.add("PEP");
        }
        if (countryHighRisk) {
            reasons.add("HIGH_RISK_COUNTRY");
        }
        boolean high = !reasons.isEmpty();
        if (!listsLoaded) {
            reasons.add("NOT_SCREENED");
        }
        boolean incomplete = country == null
                || (type == PartyType.INDIVIDUAL && !hasDateOfBirth)
                || (type == PartyType.BUSINESS && !hasRegistrationNo);
        if (incomplete) {
            reasons.add("INCOMPLETE_DATA");
        }
        RiskLevel level = high ? RiskLevel.HIGH : reasons.isEmpty() ? RiskLevel.LOW : RiskLevel.MEDIUM;
        List<String> found = new ArrayList<>();
        sanctionsMatches.forEach(m -> found.add("Sanctions: " + m));
        pepMatches.forEach(m -> found.add("PEP: " + m));
        String detail = found.isEmpty() ? null : String.join("; ", found);
        if (detail != null && detail.length() > 1000) {
            detail = detail.substring(0, 1000);
        }
        return new RiskAssessment(level, reasons, !pepMatches.isEmpty(), !sanctionsMatches.isEmpty(), detail);
    }
}
