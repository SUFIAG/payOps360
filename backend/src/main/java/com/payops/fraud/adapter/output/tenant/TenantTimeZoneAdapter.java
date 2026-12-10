package com.payops.fraud.adapter.output.tenant;

import com.payops.fraud.application.port.output.TenantTimeZone;
import com.payops.identity.application.port.input.OrganizationDirectoryUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.ZoneId;

@Component("fraudTenantTimeZoneAdapter")
@RequiredArgsConstructor
class TenantTimeZoneAdapter implements TenantTimeZone {

    private static final ZoneId DEFAULT = ZoneId.of("Asia/Riyadh");

    private final OrganizationDirectoryUseCase organizations;

    @Override
    public ZoneId of(long organizationId) {
        try {
            String zone = organizations.timeZone(organizationId);
            return zone == null || zone.isBlank() ? DEFAULT : ZoneId.of(zone);
        } catch (DateTimeException | com.payops.shared.domain.NotFoundException e) {
            return DEFAULT;
        }
    }
}
