package com.payops.payment.domain;

import java.util.List;

/**
 * Fraud decision recorded on a payment.
 *
 * @param ruleSetVersion version of the organisation's fraud rule set that judged the payment;
 *                       null when the organisation had none
 * @param reasons        human readable reasons (not persisted on the payment; see the fraud case)
 */
public record FraudVerdict(PaymentFraudDecision decision, int score, Integer ruleSetVersion, List<String> reasons) {

    public FraudVerdict {
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }
}
