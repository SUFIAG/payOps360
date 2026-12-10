package com.payops.iso20022.adapter.output.tenant;

import com.payops.identity.application.port.input.OrganizationDirectoryUseCase;
import com.payops.iso20022.application.port.output.OrganizationTimeZone;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;

@Component
@RequiredArgsConstructor
class OrganizationTimeZoneAdapter implements OrganizationTimeZone {

    private final OrganizationDirectoryUseCase organizations;

    @Override
    public ZoneId of(long organizationId) {
        try {
            String zone = organizations.timeZone(organizationId);
            return zone == null || zone.isBlank() ? ZoneOffset.UTC : ZoneId.of(zone);
        } catch (DateTimeException e) {
            return ZoneOffset.UTC;
        }
    }
}
