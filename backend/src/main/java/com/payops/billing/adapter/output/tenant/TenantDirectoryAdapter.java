package com.payops.billing.adapter.output.tenant;

import com.payops.billing.application.port.output.TenantDirectory;
import com.payops.identity.application.port.input.OrganizationDirectoryUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.List;

@Component
@RequiredArgsConstructor
class TenantDirectoryAdapter implements TenantDirectory {

    private final OrganizationDirectoryUseCase organizations;

    @Override
    public ZoneId timeZone(long organizationId) {
        return ZoneId.of(organizations.timeZone(organizationId));
    }

    @Override
    public List<Long> activeOrganizationIds() {
        return organizations.activeOrganizationIds();
    }
}
