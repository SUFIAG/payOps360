package com.payops.billing.application.port.input;

public interface StatementFreezeUseCase {

    /** Freezes every organisation's last closed month once; returns the number frozen now. */
    int freezeClosedMonths();
}
