package com.payops.identity.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.identity.application.port.input.ApiKeyAuthenticationUseCase;
import com.payops.identity.application.port.input.ApiKeyUseCase;
import com.payops.identity.application.port.output.ApiKeyRepository;
import com.payops.identity.application.port.output.UserRepository;
import com.payops.identity.domain.ApiKey;
import com.payops.identity.domain.Permission;
import com.payops.identity.domain.User;
import com.payops.identity.domain.UserStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * API key lifecycle and authentication. The creator must hold every scope it grants; at each request
 * the key's permissions are cut down to what the creator still holds, and a disabled creator
 * disables the key.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ApiKeyService implements ApiKeyUseCase, ApiKeyAuthenticationUseCase {

    private static final int MAX_KEY_LENGTH = 128;
    private static final int MAX_EXPIRY_DAYS = 730;
    private static final Duration TOUCH_INTERVAL = Duration.ofMinutes(1);

    private final ApiKeyRepository keys;
    private final UserRepository users;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public List<ApiKeyView> list(long organizationId) {
        Instant now = clock.instant();
        List<ApiKey> all = keys.findAll(organizationId);
        Map<Long, String> creators = all.stream().map(ApiKey::createdBy).distinct()
                .map(users::findById).flatMap(Optional::stream)
                .collect(Collectors.toMap(User::id, User::email, (a, b) -> a));
        return all.stream().map(k -> view(k, creators.get(k.createdBy()), now)).toList();
    }

    @Override
    public CreatedApiKey create(Actor actor, String name, List<String> scopes, Integer expiresInDays,
                                RequestContext context) {
        if (actor.isSystem()) {
            throw new DomainException("API_KEY_INVALID", "API keys must be created by a user");
        }
        if (name == null || name.isBlank() || name.length() > 80) {
            throw new DomainException("API_KEY_INVALID", "Name is required (at most 80 characters)");
        }
        Set<Permission> granted;
        try {
            granted = ApiKey.validateScopes(scopes);
        } catch (IllegalArgumentException e) {
            throw new DomainException("API_KEY_INVALID", e.getMessage());
        }
        User creator = users.findById(actor.userId()).orElseThrow(() -> new NotFoundException("User", actor.userId()));
        Set<Permission> held = creator.role().permissions();
        List<String> missing = granted.stream().filter(p -> !held.contains(p)).map(Enum::name).sorted().toList();
        if (!missing.isEmpty()) {
            throw new DomainException("API_KEY_INVALID", "You cannot grant scopes you do not hold: "
                    + String.join(", ", missing));
        }
        if (expiresInDays != null && (expiresInDays < 1 || expiresInDays > MAX_EXPIRY_DAYS)) {
            throw new DomainException("API_KEY_INVALID", "Expiry must be between 1 and " + MAX_EXPIRY_DAYS + " days");
        }
        Instant now = clock.instant();
        if (keys.countActive(actor.organizationId(), now) >= ApiKey.MAX_KEYS_PER_ORGANIZATION) {
            throw new DomainException("API_KEY_LIMIT", "An organisation can have at most "
                    + ApiKey.MAX_KEYS_PER_ORGANIZATION + " active API keys; revoke one first");
        }
        String raw = ApiKey.generate();
        ApiKey key = keys.create(new ApiKey(null, UUID.randomUUID(), actor.organizationId(), name.trim(),
                ApiKey.displayPrefix(raw), granted, actor.userId(), now,
                expiresInDays == null ? null : now.plus(Duration.ofDays(expiresInDays)), null, null), ApiKey.hash(raw));
        audit(actor, AuditAction.API_KEY_CREATED, key.publicId(), context, Map.of("name", key.name(),
                "prefix", key.keyPrefix(), "scopes", granted.stream().map(Enum::name).sorted()
                        .collect(Collectors.joining(","))));
        return new CreatedApiKey(view(key, creator.email(), now), raw);
    }

    @Override
    public void revoke(Actor actor, UUID keyId, RequestContext context) {
        ApiKey key = keys.findByPublicId(actor.organizationId(), keyId)
                .orElseThrow(() -> new NotFoundException("API key", keyId));
        if (key.revokedAt() == null) {
            keys.revoke(key.id(), clock.instant());
            audit(actor, AuditAction.API_KEY_REVOKED, key.publicId(), context, Map.of("prefix", key.keyPrefix()));
        }
    }

    @Override
    public List<String> grantableScopes() {
        return ApiKey.GRANTABLE.stream().map(Enum::name).sorted().toList();
    }

    @Override
    public Optional<ApiClient> authenticate(String rawKey) {
        if (rawKey == null || !rawKey.startsWith(ApiKey.PREFIX) || rawKey.length() > MAX_KEY_LENGTH) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        Optional<ApiKey> found = keys.findByHash(ApiKey.hash(rawKey)).filter(k -> k.usableAt(now));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ApiKey key = found.get();
        Optional<User> creator = users.findById(key.createdBy())
                .filter(u -> u.status() == UserStatus.ACTIVE && u.organizationId() == key.organizationId());
        if (creator.isEmpty()) {
            return Optional.empty();
        }
        Set<Permission> effective = key.effectivePermissions(creator.get().role());
        if (effective.isEmpty()) {
            return Optional.empty();
        }
        if (key.lastUsedAt() == null || key.lastUsedAt().isBefore(now.minus(TOUCH_INTERVAL))) {
            keys.touch(key.id(), now);
        }
        return Optional.of(new ApiClient(key.id(), key.organizationId(), key.createdBy(), "api-key:" + key.keyPrefix(),
                "API_KEY", effective.stream().map(Enum::name).sorted().toList()));
    }

    private static ApiKeyView view(ApiKey k, String creatorEmail, Instant now) {
        return new ApiKeyView(k.publicId(), k.name(), k.keyPrefix(),
                k.scopes().stream().sorted(Comparator.comparing(Enum::name)).map(Enum::name).toList(),
                creatorEmail, k.createdAt(), k.expiresAt(), k.lastUsedAt(), k.revokedAt(), k.usableAt(now));
    }

    private void audit(Actor actor, AuditAction action, UUID keyId, RequestContext context,
                       Map<String, String> details) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(), action, "API_KEY",
                keyId.toString(), AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(), details,
                clock.instant()));
    }

}
