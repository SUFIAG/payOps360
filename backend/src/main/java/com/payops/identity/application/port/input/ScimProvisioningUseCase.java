package com.payops.identity.application.port.input;

import com.payops.identity.domain.Role;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * User and role-group provisioning by the organisation's identity provider (SCIM 2.0).
 * Every call is scoped to the organisation that owns the SCIM token.
 */
public interface ScimProvisioningUseCase {

    UserPage listUsers(long organizationId, UserFilter filter, int startIndex, int count);

    ProvisionedUser getUser(long organizationId, UUID id);

    ProvisionedUser createUser(long organizationId, UserAttributes attributes, RequestContext context);

    ProvisionedUser replaceUser(long organizationId, UUID id, UserAttributes attributes, RequestContext context);

    ProvisionedUser patchUser(long organizationId, UUID id, UserChanges changes, RequestContext context);

    /** Disables the account (its history stays) and ends its sessions. */
    void deleteUser(long organizationId, UUID id, RequestContext context);

    List<RoleGroup> listGroups(long organizationId);

    RoleGroup getGroup(long organizationId, Role role);

    /**
     * A user holds exactly one role: adding to a group sets that role, removing a user from the
     * group of their current role gives them the organisation's default role.
     */
    RoleGroup changeGroupMembers(long organizationId, Role role, Set<UUID> add, Set<UUID> remove,
                                 RequestContext context);

    enum FilterAttribute { USER_NAME, EXTERNAL_ID }

    /** {@code attribute eq "value"}; a null filter lists everything. */
    record UserFilter(FilterAttribute attribute, String value) {
    }

    record UserPage(long totalResults, int startIndex, List<ProvisionedUser> users) {
    }

    record UserAttributes(String email, String displayName, boolean active, String externalId) {
    }

    /** Null fields are left unchanged. */
    record UserChanges(String email, String displayName, String givenName, String familyName, Boolean active,
                       String externalId) {
    }

    record ProvisionedUser(UUID id, String email, String fullName, boolean active, String externalId, Role role,
                           Instant createdAt) {
    }

    record RoleGroup(Role role, List<Member> members) {
    }

    record Member(UUID id, String email) {
    }
}
