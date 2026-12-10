package com.payops.kyc.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record KycProfile(Long id, long organizationId, String customerRef, PartyType partyType, String fullName,
                         String country, LocalDate dateOfBirth, String registrationNo, KycStatus status,
                         RiskLevel riskLevel, List<String> riskReasons, boolean pepMatch, boolean sanctionsMatch,
                         String screeningDetail, Instant lastScreenedAt, String provider, String providerRef,
                         String providerStatus, String createdByEmail, String decidedByEmail, String decisionNote,
                         Instant verifiedAt, Instant nextReviewAt, Instant createdAt, Instant updatedAt,
                         long version) {

    public KycProfile {
        riskReasons = riskReasons == null ? List.of() : List.copyOf(riskReasons);
    }

    public KycProfile withScreening(RiskAssessment a, Instant at) {
        return new KycProfile(id, organizationId, customerRef, partyType, fullName, country, dateOfBirth,
                registrationNo, status, a.level(), a.reasons(), a.pepMatch(), a.sanctionsMatch(), a.detail(), at,
                provider, providerRef, providerStatus, createdByEmail, decidedByEmail, decisionNote, verifiedAt,
                nextReviewAt, createdAt, at, version);
    }

    public KycProfile withStatus(KycStatus newStatus, String by, String note, Instant at) {
        Instant verified = newStatus == KycStatus.VERIFIED ? at : verifiedAt;
        Instant review = newStatus == KycStatus.VERIFIED ? at.atZone(java.time.ZoneOffset.UTC)
                .plusYears(riskLevel.reviewYears()).toInstant() : nextReviewAt;
        return new KycProfile(id, organizationId, customerRef, partyType, fullName, country, dateOfBirth,
                registrationNo, newStatus, riskLevel, riskReasons, pepMatch, sanctionsMatch, screeningDetail,
                lastScreenedAt, provider, providerRef, providerStatus, createdByEmail, by == null ? decidedByEmail : by,
                note == null ? decisionNote : note, verified, review, createdAt, at, version);
    }

    public KycProfile withProvider(String newProvider, String ref, String providerResult, Instant at) {
        return new KycProfile(id, organizationId, customerRef, partyType, fullName, country, dateOfBirth,
                registrationNo, status, riskLevel, riskReasons, pepMatch, sanctionsMatch, screeningDetail,
                lastScreenedAt, newProvider == null ? provider : newProvider, ref == null ? providerRef : ref,
                providerResult, createdByEmail, decidedByEmail, decisionNote, verifiedAt, nextReviewAt, createdAt, at,
                version);
    }

    public KycProfile withDetails(PartyType type, String name, String newCountry, LocalDate dob, String regNo,
                                  Instant at) {
        return new KycProfile(id, organizationId, customerRef, type, name, newCountry, dob, regNo, status, riskLevel,
                riskReasons, pepMatch, sanctionsMatch, screeningDetail, lastScreenedAt, provider, providerRef,
                providerStatus, createdByEmail, decidedByEmail, decisionNote, verifiedAt, nextReviewAt, createdAt, at,
                version);
    }

    /** True when the identity data a verification relied on differs. */
    public boolean identityDiffers(PartyType type, String name, String newCountry, LocalDate dob, String regNo) {
        return partyType != type || !fullName.equals(name) || !java.util.Objects.equals(country, newCountry)
                || !java.util.Objects.equals(dateOfBirth, dob) || !java.util.Objects.equals(registrationNo, regNo);
    }
}
