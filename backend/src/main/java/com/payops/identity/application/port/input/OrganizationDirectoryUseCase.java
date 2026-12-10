package com.payops.identity.application.port.input;

import java.util.List;

/**
 * Organisation facts that other modules (billing) need, without exposing identity internals.
 */
public interface OrganizationDirectoryUseCase {

    List<Long> activeOrganizationIds();

    /** Accounts that occupy a plan seat: every status except disabled. */
    long seatsInUse(long organizationId);

    String timeZone(long organizationId);
}
