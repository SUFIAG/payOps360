package com.payops.identity.application.port.output;

import com.payops.shared.application.Actor;

/**
 * The commercial plan's seat limit. Throws
 * {@link com.payops.shared.domain.QuotaExceededException} when {@code seatsAfterChange}
 * would exceed it.
 */
public interface SeatAllowance {

    void require(Actor actor, long seatsAfterChange);
}
