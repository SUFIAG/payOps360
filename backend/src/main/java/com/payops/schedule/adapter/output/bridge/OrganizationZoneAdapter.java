package com.payops.schedule.adapter.output.bridge;

import com.payops.identity.application.port.input.OrganizationDirectoryUseCase;
import com.payops.schedule.application.port.output.OrganizationZonePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.ZoneId;

@Slf4j
@Component
@RequiredArgsConstructor
class OrganizationZoneAdapter implements OrganizationZonePort {

    static final ZoneId DEFAULT = ZoneId.of("Asia/Riyadh");

    private final OrganizationDirectoryUseCase organizations;

    @Override
    public ZoneId zoneOf(long organizationId) {
        String id = organizations.timeZone(organizationId);
        if (id == null || id.isBlank()) {
            return DEFAULT;
        }
        try {
            return ZoneId.of(id);
        } catch (DateTimeException e) {
            log.warn("Organisation {} has an invalid time zone '{}'; using {}", organizationId, id, DEFAULT);
            return DEFAULT;
        }
    }
}
