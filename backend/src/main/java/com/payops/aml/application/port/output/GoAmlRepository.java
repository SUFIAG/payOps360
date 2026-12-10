package com.payops.aml.application.port.output;

import com.payops.aml.domain.GoAmlSettings;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface GoAmlRepository {

    Optional<GoAmlSettings> settings(long organizationId);

    /** {@code credential}: null keeps the stored one, blank clears it. Encrypted by the adapter. */
    void saveSettings(GoAmlSettings settings, String credential);

    Optional<String> credential(long organizationId);

    void recordSubmission(Submission submission);

    List<Submission> submissions(long organizationId, long caseId);

    record Submission(long organizationId, long caseId, String mode, boolean success, Integer httpStatus,
                      String fiuReference, String responseExcerpt, String documentSha256, Long submittedBy,
                      String submittedByEmail, Instant submittedAt) {
    }
}
