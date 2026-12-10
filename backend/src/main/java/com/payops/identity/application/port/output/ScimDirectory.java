package com.payops.identity.application.port.output;

import com.payops.identity.domain.Role;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Queries and links needed by SCIM provisioning that the user aggregate does not cover:
 * offset paging, role membership and the identity provider's external id.
 */
public interface ScimDirectory {

    /** User ids of the organisation ordered by id, for SCIM {@code startIndex}/{@code count} paging. */
    List<Long> userIds(long organizationId, int offset, int limit);

    long countUsers(long organizationId);

    List<Long> userIdsWithRole(long organizationId, Role role);

    Optional<Long> userIdByExternalId(long organizationId, String externalId);

    Optional<String> externalId(long userId);

    Map<Long, String> externalIds(List<Long> userIds);

    /** Sets or (with {@code null}) clears the external id. */
    void linkExternalId(long organizationId, long userId, String externalId);
}
