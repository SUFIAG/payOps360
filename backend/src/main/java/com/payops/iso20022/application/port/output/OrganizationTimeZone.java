package com.payops.iso20022.application.port.output;

import java.time.ZoneId;

public interface OrganizationTimeZone {

    /** The organisation's configured time zone (UTC when unknown). */
    ZoneId of(long organizationId);
}
