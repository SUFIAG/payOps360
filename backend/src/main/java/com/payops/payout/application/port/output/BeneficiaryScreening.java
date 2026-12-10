package com.payops.payout.application.port.output;

import com.payops.payout.domain.BeneficiaryScreeningStatus;

/** Screens a beneficiary against the sanctions lists and high-risk countries (screening module). */
public interface BeneficiaryScreening {

    /**
     * Never throws for internal problems: when the lists are not loaded the status is
     * NOT_SCREENED. A potential match yields PENDING_REVIEW with a short description.
     */
    Outcome screen(String name, String country);

    record Outcome(BeneficiaryScreeningStatus status, String detail) {
    }
}
