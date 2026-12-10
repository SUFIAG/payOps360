package com.payops.billing.application.port.output;

import java.time.ZoneId;
import java.util.List;

public interface TenantDirectory {

    ZoneId timeZone(long organizationId);

    List<Long> activeOrganizationIds();
}
