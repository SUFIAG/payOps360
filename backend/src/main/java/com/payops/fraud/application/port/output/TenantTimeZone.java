package com.payops.fraud.application.port.output;

import java.time.ZoneId;

public interface TenantTimeZone {

    /** The organisation's time zone; Asia/Riyadh when unknown. */
    ZoneId of(long organizationId);
}
