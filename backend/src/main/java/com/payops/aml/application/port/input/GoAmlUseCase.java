package com.payops.aml.application.port.input;

import com.payops.aml.application.port.output.GoAmlRepository.Submission;
import com.payops.aml.domain.GoAmlSettings;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.util.List;
import java.util.Map;

/** goAML profile, STR readiness checks and electronic submission. */
public interface GoAmlUseCase {

    SettingsView settings(long organizationId);

    SettingsView update(Actor actor, SettingsCommand command, RequestContext context);

    Readiness readiness(long organizationId, long caseId);

    /** Submits the case's STR (HTTPS mode only). Never closes the case: the MLRO records the filing. */
    SubmissionView submit(Actor actor, long caseId, RequestContext context);

    List<Submission> submissions(long organizationId, long caseId);

    record SettingsCommand(String rentityId, String rentityBranch, String reportingFirstName, String reportingLastName,
                           String reportingEmail, String reportingOccupation, String currencyCodeLocal,
                           String fundsCode, Map<String, String> transmodeCodes, Map<String, String> indicatorCodes,
                           GoAmlSettings.SubmissionMode submissionMode, String credential) {
    }

    record SettingsView(GoAmlSettings settings, boolean gatewayConfigured, List<String> gaps) {
    }

    /** @param gaps codes of missing data; empty means the report can be filed */
    record Readiness(boolean ready, List<String> gaps, List<String> customersWithoutKyc) {
    }

    record SubmissionView(boolean success, Integer httpStatus, String fiuReference, String detail) {
    }
}
