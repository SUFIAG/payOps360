package com.payops.aml.domain;

import java.time.Instant;
import java.util.List;

/**
 * What monitoring knows about a payment's customer when the payment is evaluated.
 *
 * @param recent             the customer's other payments created in the look-back window before (or at) the
 *                           evaluated payment's creation, the evaluated payment excluded
 * @param previousActivityAt creation time of the customer's latest payment before the evaluated one, null if none
 * @param priorAlerts        alerts already raised for the customer, within the look-back window
 * @param screeningHits      list references of the payment's open or confirmed screening hits
 */
public record CustomerHistory(List<MonitoredPayment> recent, Instant previousActivityAt, List<PriorAlert> priorAlerts,
                              List<String> screeningHits) {

    public CustomerHistory {
        recent = recent == null ? List.of() : List.copyOf(recent);
        priorAlerts = priorAlerts == null ? List.of() : List.copyOf(priorAlerts);
        screeningHits = screeningHits == null ? List.of() : List.copyOf(screeningHits);
    }

    public static CustomerHistory empty() {
        return new CustomerHistory(List.of(), null, List.of(), List.of());
    }

    public record PriorAlert(AmlRuleType rule, String paymentReference, Instant observedAt) {
    }
}
