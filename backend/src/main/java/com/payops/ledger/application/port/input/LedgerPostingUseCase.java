package com.payops.ledger.application.port.input;

import java.time.Instant;

/** Posts automatic entries for payments, refunds and payout items changed before {@code upTo}. */
public interface LedgerPostingUseCase {

    int postPending(Instant upTo);
}
