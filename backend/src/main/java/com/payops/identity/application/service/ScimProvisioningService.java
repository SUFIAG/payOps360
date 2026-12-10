package com.payops.identity.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.identity.application.port.input.ScimProvisioningUseCase;
import com.payops.identity.application.port.output.ScimDirectory;
import com.payops.identity.application.port.output.SeatAllowance;
import com.payops.identity.application.port.output.SessionRepository;
import com.payops.identity.application.port.output.SsoConfigurationRepository;
import com.payops.identity.application.port.output.UserRepository;
import com.payops.identity.domain.EmailAddress;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.User;
import com.payops.identity.domain.UserStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * SCIM 2.0 provisioning. Users created here have no password and sign in through SSO only.
 * Deleting a user disables it (the audit history stays) and ends its sessions. Role groups are
 * the fixed role catalogue; a user is a member of exactly one.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ScimProvisioningService implements ScimProvisioningUseCase {

    static final String SCIM_ACTOR = "scim-provisioning";
    private static final int MAX_EXTERNAL_ID = 255;

    private final UserRepository users;
    private final ScimDirectory directory;
    private final SessionRepository sessions;
    private final SsoConfigurationRepository configurations;
    private final SeatAllowance seats;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public UserPage listUsers(long organizationId, UserFilter filter, int startIndex, int count) {
        int start = Math.max(1, startIndex);
        int size = Math.max(0, Math.min(count, 100));
        if (filter != null) {
            Optional<User> match = switch (filter.attribute()) {
                case USER_NAME -> users.findByEmail(filter.value().trim().toLowerCase())
                        .filter(u -> u.organizationId() == organizationId);
                case EXTERNAL_ID -> directory.userIdByExternalId(organizationId, filter.value())
                        .flatMap(users::findById);
            };
            List<ProvisionedUser> found = match.map(u -> List.of(view(u, directory.externalId(u.id()).orElse(null))))
                    .orElse(List.of());
            List<ProvisionedUser> page = start > 1 || size == 0 ? List.of() : found;
            return new UserPage(found.size(), start, page);
        }
        long total = directory.countUsers(organizationId);
        List<Long> ids = size == 0 ? List.of() : directory.userIds(organizationId, start - 1, size);
        Map<Long, String> externalIds = directory.externalIds(ids);
        List<ProvisionedUser> page = new ArrayList<>();
        for (Long id : ids) {
            users.findById(id).ifPresent(u -> page.add(view(u, externalIds.get(id))));
        }
        return new UserPage(total, start, page);
    }

    @Override
    @Transactional(readOnly = true)
    public ProvisionedUser getUser(long organizationId, UUID id) {
        User user = load(organizationId, id);
        return view(user, directory.externalId(user.id()).orElse(null));
    }

    @Override
    public ProvisionedUser createUser(long organizationId, UserAttributes attributes, RequestContext context) {
        String email = EmailAddress.normalize(attributes.email());
        if (users.existsByEmail(email)) {
            throw new ConflictException("EMAIL_UNAVAILABLE", "A user with this userName already exists");
        }
        String externalId = externalId(attributes.externalId());
        if (externalId != null && directory.userIdByExternalId(organizationId, externalId).isPresent()) {
            throw new ConflictException("EXTERNAL_ID_TAKEN", "A user with this externalId already exists");
        }
        if (attributes.active()) {
            seats.require(actor(organizationId), users.countSeats(organizationId) + 1);
        }
        String name = name(attributes.displayName(), email);
        User user = users.save(User.provisionExternal(organizationId, email, name, defaultRole(organizationId),
                attributes.active(), clock.instant()));
        if (externalId != null) {
            directory.linkExternalId(organizationId, user.id(), externalId);
        }
        audit(organizationId, user, AuditAction.SCIM_USER_PROVISIONED, context,
                Map.of("role", user.role().name(), "active", String.valueOf(attributes.active())));
        return view(user, externalId);
    }

    @Override
    public ProvisionedUser replaceUser(long organizationId, UUID id, UserAttributes attributes, RequestContext context) {
        // PUT replaces the resource: an omitted externalId is cleared, an omitted name is kept.
        return patchUser(organizationId, id, new UserChanges(attributes.email(), attributes.displayName(), null, null,
                attributes.active(), attributes.externalId() == null ? "" : attributes.externalId()), context);
    }

    @Override
    public ProvisionedUser patchUser(long organizationId, UUID id, UserChanges changes, RequestContext context) {
        User user = load(organizationId, id);
        Map<String, String> changed = new LinkedHashMap<>();

        if (changes.email() != null) {
            String email = EmailAddress.normalize(changes.email());
            if (!email.equals(user.email())) {
                if (users.existsByEmail(email)) {
                    throw new ConflictException("EMAIL_UNAVAILABLE", "A user with this userName already exists");
                }
                user.changeEmail(email);
                changed.put("email", "changed");
            }
        }
        String newName = composeName(user.fullName(), changes);
        if (newName != null && !newName.equals(user.fullName())) {
            user.rename(newName);
            changed.put("name", "changed");
        }
        String externalId = directory.externalId(user.id()).orElse(null);
        if (changes.externalId() != null) {
            String requested = externalId(changes.externalId());
            if (!Objects.equals(requested, externalId)) {
                if (requested != null && directory.userIdByExternalId(organizationId, requested)
                        .filter(other -> other.longValue() != user.id()).isPresent()) {
                    throw new ConflictException("EXTERNAL_ID_TAKEN", "A user with this externalId already exists");
                }
                directory.linkExternalId(organizationId, user.id(), requested);
                externalId = requested;
                changed.put("externalId", "changed");
            }
        }
        User saved = users.save(user);
        if (changes.active() != null) {
            setActive(organizationId, saved, changes.active(), context);
            saved = users.findById(saved.id()).orElseThrow();
        }
        if (!changed.isEmpty()) {
            audit(organizationId, saved, AuditAction.SCIM_USER_PROVISIONED, context, changed);
        }
        return view(saved, externalId);
    }

    @Override
    public void deleteUser(long organizationId, UUID id, RequestContext context) {
        setActive(organizationId, load(organizationId, id), false, context);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoleGroup> listGroups(long organizationId) {
        return Arrays.stream(Role.values()).map(r -> group(organizationId, r)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public RoleGroup getGroup(long organizationId, Role role) {
        return group(organizationId, role);
    }

    @Override
    public RoleGroup changeGroupMembers(long organizationId, Role role, Set<UUID> add, Set<UUID> remove,
                                       RequestContext context) {
        Role fallback = defaultRole(organizationId);
        for (UUID id : remove) {
            User user = load(organizationId, id);
            if (user.role() == role && role != fallback) {
                changeRole(organizationId, user, fallback, context);
            }
        }
        for (UUID id : add) {
            User user = load(organizationId, id);
            if (user.role() != role) {
                changeRole(organizationId, user, role, context);
            }
        }
        return group(organizationId, role);
    }

    // ------------------------------------------------------------------------

    private void setActive(long organizationId, User user, boolean active, RequestContext context) {
        boolean disabled = user.status() == UserStatus.DISABLED;
        if (active && disabled) {
            seats.require(actor(organizationId), users.countSeats(organizationId) + 1);
            user.enable();
            users.save(user);
            audit(organizationId, user, AuditAction.SCIM_USER_PROVISIONED, context, Map.of("active", "true"));
        } else if (!active && !disabled) {
            if (user.status() != UserStatus.ACTIVE) {
                throw new DomainException("USER_NOT_ONBOARDED",
                        "This user has not completed onboarding; revoke the invitation in PayOps360 instead");
            }
            requireAnotherAdmin(organizationId, user);
            user.disable();
            users.save(user);
            int revoked = sessions.revokeAllForUser(user.id(), "SCIM_DEPROVISIONED", clock.instant());
            audit(organizationId, user, AuditAction.SCIM_USER_DEPROVISIONED, context,
                    Map.of("revokedSessions", String.valueOf(revoked)));
        }
    }

    private void changeRole(long organizationId, User user, Role role, RequestContext context) {
        if (role != Role.ADMIN) {
            requireAnotherAdmin(organizationId, user);
        }
        Role previous = user.role();
        user.changeRole(role);
        users.save(user);
        sessions.revokeAllForUser(user.id(), "ROLE_CHANGED", clock.instant());
        audit(organizationId, user, AuditAction.USER_ROLE_CHANGED, context,
                Map.of("from", previous.name(), "to", role.name(), "source", "SCIM"));
    }

    /** The identity provider must never lock the organisation out of its own administration. */
    private void requireAnotherAdmin(long organizationId, User user) {
        if (user.role() == Role.ADMIN && user.status() == UserStatus.ACTIVE && users.countActiveAdmins(organizationId) <= 1) {
            throw new DomainException("LAST_ADMIN", "The organization's last active administrator cannot be "
                    + "deactivated or moved to another role through SCIM");
        }
    }

    private RoleGroup group(long organizationId, Role role) {
        List<Member> members = new ArrayList<>();
        for (Long id : directory.userIdsWithRole(organizationId, role)) {
            users.findById(id).ifPresent(u -> members.add(new Member(u.publicId(), u.email())));
        }
        return new RoleGroup(role, members);
    }

    private User load(long organizationId, UUID id) {
        return users.findByPublicId(organizationId, id).orElseThrow(() -> new NotFoundException("User", id));
    }

    private Role defaultRole(long organizationId) {
        return configurations.find(organizationId).map(SsoConfiguration::defaultRole).orElse(Role.ANALYST);
    }

    private static Actor actor(long organizationId) {
        return Actor.system(organizationId);
    }

    private static String externalId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_EXTERNAL_ID) {
            throw new DomainException("EXTERNAL_ID_INVALID", "externalId is longer than " + MAX_EXTERNAL_ID);
        }
        return trimmed;
    }

    private static String name(String displayName, String email) {
        if (displayName != null && !displayName.isBlank()) {
            String trimmed = displayName.trim();
            return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
        }
        int at = email.indexOf('@');
        return at > 0 ? email.substring(0, at) : "User";
    }

    /** The new full name, or null when the change carries no name attribute. */
    static String composeName(String current, UserChanges changes) {
        if (changes.displayName() != null && !changes.displayName().isBlank()) {
            return name(changes.displayName(), "");
        }
        if (changes.givenName() == null && changes.familyName() == null) {
            return null;
        }
        String[] parts = current == null ? new String[0] : current.trim().split("\\s+", 2);
        String given = changes.givenName() != null ? changes.givenName().trim() : (parts.length > 0 ? parts[0] : "");
        String family = changes.familyName() != null ? changes.familyName().trim() : (parts.length > 1 ? parts[1] : "");
        String composed = (given + " " + family).trim();
        return composed.isEmpty() ? null : name(composed, "");
    }

    private ProvisionedUser view(User user, String externalId) {
        return new ProvisionedUser(user.publicId(), user.email(), user.fullName(),
                user.status() != UserStatus.DISABLED, externalId, user.role(), user.createdAt());
    }

    private void audit(long organizationId, User target, AuditAction action, RequestContext context,
                       Map<String, String> details) {
        auditTrail.record(new AuditEntry(organizationId, null, SCIM_ACTOR, action, "USER",
                target.publicId().toString(), AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(),
                details, clock.instant()));
    }
}
