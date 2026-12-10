package com.payops.billing.application.port.output;

import com.payops.billing.domain.Statement;

/**
 * Collects a frozen statement through a payment gateway (for example Moyasar, HyperPay or
 * Stripe). No adapter ships yet: statements are invoiced manually until one is added, and
 * the statement job skips collection when no bean implements this port.
 */
public interface PaymentGateway {

    /** @return the gateway's reference for the charge or invoice */
    String collect(long organizationId, Statement statement);
}
