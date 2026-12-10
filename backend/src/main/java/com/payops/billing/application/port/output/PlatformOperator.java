package com.payops.billing.application.port.output;

/** Which organisation runs the platform (and so may manage every tenant's invoices). */
public interface PlatformOperator {

    boolean is(long organizationId);
}
