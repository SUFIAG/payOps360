package com.payops.schedule.application.port.output;

import java.time.ZoneId;

/** The organisation's configured time zone (regional settings). */
public interface OrganizationZonePort {

    ZoneId zoneOf(long organizationId);
}
