package com.payops.aml.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The reporting entity's goAML profile. The FIU assigns {@code rentityId} at registration and
 * publishes the lookup codes (funds type, transmode, indicators); they differ between FIUs, so they
 * are configured here instead of hard-coded.
 *
 * @param transmodeCodes payment method (CARD, BANK_TRANSFER ...) or {@code DEFAULT} to FIU transmode code
 * @param indicatorCodes AML rule name or {@code DEFAULT} to FIU report indicator code
 */
public record GoAmlSettings(long organizationId, String rentityId, String rentityBranch, String reportingFirstName,
                            String reportingLastName, String reportingEmail, String reportingOccupation,
                            String currencyCodeLocal, String fundsCode, Map<String, String> transmodeCodes,
                            Map<String, String> indicatorCodes, SubmissionMode submissionMode,
                            boolean credentialStored, Instant updatedAt, String updatedByEmail) {

    public enum SubmissionMode { MANUAL, HTTPS }

    public static GoAmlSettings empty(long organizationId) {
        return new GoAmlSettings(organizationId, null, null, null, null, null, null, "SAR", null, Map.of(), Map.of(),
                SubmissionMode.MANUAL, false, null, null);
    }

    public String transmodeFor(String method) {
        String code = method == null ? null : transmodeCodes.get(method);
        return code != null ? code : transmodeCodes.get("DEFAULT");
    }

    public String indicatorFor(String rule) {
        String code = indicatorCodes.get(rule);
        return code != null ? code : indicatorCodes.get("DEFAULT");
    }

    /** What is missing from the profile itself before any report can be filed. */
    public List<String> profileGaps() {
        List<String> gaps = new ArrayList<>();
        if (blank(rentityId)) gaps.add("RENTITY_ID");
        if (blank(reportingFirstName) || blank(reportingLastName)) gaps.add("REPORTING_PERSON");
        if (blank(reportingEmail)) gaps.add("REPORTING_EMAIL");
        if (blank(fundsCode)) gaps.add("FUNDS_CODE");
        if (blank(transmodeCodes.get("DEFAULT"))) gaps.add("TRANSMODE_DEFAULT");
        if (blank(indicatorCodes.get("DEFAULT"))) gaps.add("INDICATOR_DEFAULT");
        return gaps;
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
