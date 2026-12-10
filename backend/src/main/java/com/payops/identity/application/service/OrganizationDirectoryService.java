package com.payops.identity.application.service;

import com.payops.identity.application.port.input.OrganizationDirectoryUseCase;
import com.payops.identity.application.port.output.OrganizationRepository;
import com.payops.identity.application.port.output.UserRepository;
import com.payops.identity.domain.Organization;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrganizationDirectoryService implements OrganizationDirectoryUseCase {

    private final OrganizationRepository organizations;
    private final UserRepository users;

    @Override
    public List<Long> activeOrganizationIds() {
        return organizations.findAllActive().stream().map(Organization::id).toList();
    }

    @Override
    public long seatsInUse(long organizationId) {
        return users.countSeats(organizationId);
    }

    @Override
    public String timeZone(long organizationId) {
        return organizations.findById(organizationId).map(Organization::timeZone).orElse(Organization.DEFAULT_TIME_ZONE);
    }
}
