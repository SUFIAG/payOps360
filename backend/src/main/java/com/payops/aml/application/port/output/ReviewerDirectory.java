package com.payops.aml.application.port.output;

import java.util.Optional;

/** Users who may work AML cases. */
public interface ReviewerDirectory {

    /** An active user of the organisation with the AML_REVIEW permission. */
    Optional<Reviewer> find(long organizationId, String email);

    record Reviewer(long userId, String email) {
    }
}
