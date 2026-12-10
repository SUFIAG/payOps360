package com.payops.connector.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.connector.application.port.input.ConnectorAdminUseCase;
import com.payops.connector.application.port.output.ConnectionRepository;
import com.payops.connector.application.port.output.InboundEventRepository;
import com.payops.connector.application.port.output.ProviderLookup;
import com.payops.connector.application.port.output.SecretVault;
import com.payops.connector.domain.ConnectorEnvironment;
import com.payops.connector.domain.InboundEvent;
import com.payops.connector.domain.ProviderConnection;
import com.payops.connector.domain.WebhookEventStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class ConnectorAdminService implements ConnectorAdminUseCase {

    static final int MAX_SECRET_LENGTH = 500;
    static final int MIN_WEBHOOK_SECRET_LENGTH = 16;

    private final ConnectionRepository connections;
    private final InboundEventRepository events;
    private final ProviderLookup providers;
    private final SecretVault vault;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public List<ConnectionView> list(Actor actor) {
        return connections.list(actor.organizationId()).stream().map(this::view).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ConnectionView get(Actor actor, long id) {
        return view(load(actor.organizationId(), id));
    }

    @Override
    public ConnectionView create(Actor actor, CreateCommand command, RequestContext context) {
        long org = actor.organizationId();
        if (command.connectorType() == null) {
            throw new DomainException("INVALID_CONNECTOR", "connectorType must be STRIPE, CHECKOUT or TAP");
        }
        ProviderLookup.ProviderRef provider = providers.byCode(org, command.providerCode())
                .orElseThrow(() -> new NotFoundException("Provider", command.providerCode()));
        if (connections.findByProvider(org, provider.id()).isPresent()) {
            throw new ConflictException("CONNECTION_EXISTS", "Provider '" + provider.code()
                    + "' already has a connection; update it instead");
        }
        String webhookSecret = requireWebhookSecret(command.webhookSecret());
        String apiKey = optionalApiKey(command.apiKey());
        Instant now = clock.instant();
        ProviderConnection saved = connections.insert(new ProviderConnection(null, org, provider.id(),
                command.connectorType(), UUID.randomUUID(), vault.encrypt(webhookSecret),
                apiKey == null ? null : vault.encrypt(apiKey),
                command.environment() == null ? ConnectorEnvironment.SANDBOX : command.environment(),
                command.settleOnCapture() == null || command.settleOnCapture(), true, now, now));
        audit(actor, saved, context, "created", List.of("connectorType=" + saved.type(),
                "environment=" + saved.environment(), "apiKey=" + (apiKey != null)));
        return view(saved);
    }

    @Override
    public ConnectionView update(Actor actor, long id, UpdateCommand command, RequestContext context) {
        ProviderConnection current = load(actor.organizationId(), id);
        List<String> changes = new ArrayList<>();
        String webhookSecret = current.webhookSecretEncrypted();
        if (command.webhookSecret() != null) {
            webhookSecret = vault.encrypt(requireWebhookSecret(command.webhookSecret()));
            changes.add("webhookSecret=rotated");
        }
        String apiKey = current.apiKeyEncrypted();
        if (command.apiKey() != null) {
            String plain = optionalApiKey(command.apiKey());
            apiKey = plain == null ? null : vault.encrypt(plain);
            changes.add(plain == null ? "apiKey=removed" : "apiKey=rotated");
        }
        ConnectorEnvironment environment = current.environment();
        if (command.environment() != null && command.environment() != environment) {
            environment = command.environment();
            changes.add("environment=" + environment);
        }
        boolean active = current.active();
        if (command.active() != null && command.active() != active) {
            active = command.active();
            changes.add("active=" + active);
        }
        boolean settleOnCapture = current.settleOnCapture();
        if (command.settleOnCapture() != null && command.settleOnCapture() != settleOnCapture) {
            settleOnCapture = command.settleOnCapture();
            changes.add("settleOnCapture=" + settleOnCapture);
        }
        if (changes.isEmpty()) {
            return view(current);
        }
        ProviderConnection saved = connections.update(new ProviderConnection(current.id(), current.organizationId(),
                current.providerId(), current.type(), current.endpointId(), webhookSecret, apiKey, environment,
                settleOnCapture, active, current.createdAt(), clock.instant()));
        audit(actor, saved, context, "updated", changes);
        return view(saved);
    }

    @Override
    public ConnectionView deactivate(Actor actor, long id, RequestContext context) {
        return update(actor, id, new UpdateCommand(null, null, null, false, null), context);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InboundEvent> events(Actor actor, long id, int limit) {
        ProviderConnection connection = load(actor.organizationId(), id);
        return events.recent(actor.organizationId(), connection.id(), Math.max(1, Math.min(limit, 200)));
    }

    private ConnectionView view(ProviderConnection c) {
        ProviderLookup.ProviderRef provider = providers.byId(c.organizationId(), c.providerId()).orElse(null);
        Map<WebhookEventStatus, Long> counts = events.countsSince(c.organizationId(), c.id(),
                clock.instant().minus(Duration.ofHours(24)));
        Map<String, Long> last24h = new LinkedHashMap<>();
        for (WebhookEventStatus status : WebhookEventStatus.values()) {
            last24h.put(status.name(), counts.getOrDefault(status, 0L));
        }
        return new ConnectionView(c.id(), c.providerId(), provider == null ? null : provider.code(),
                provider == null ? null : provider.name(), c.type(), c.environment(), c.active(),
                c.settleOnCapture(), c.hasApiKey(), c.webhookPath(), c.createdAt(), c.updatedAt(),
                events.lastReceived(c.organizationId(), c.id()).orElse(null), last24h);
    }

    private ProviderConnection load(long org, long id) {
        return connections.findById(org, id).orElseThrow(() -> new NotFoundException("Connection", id));
    }

    private static String requireWebhookSecret(String value) {
        String secret = value == null ? "" : value.trim();
        if (secret.length() < MIN_WEBHOOK_SECRET_LENGTH || secret.length() > MAX_SECRET_LENGTH) {
            throw new DomainException("INVALID_WEBHOOK_SECRET", "The webhook signing secret must be "
                    + MIN_WEBHOOK_SECRET_LENGTH + " to " + MAX_SECRET_LENGTH + " characters");
        }
        return secret;
    }

    private static String optionalApiKey(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String key = value.trim();
        if (key.length() > MAX_SECRET_LENGTH) {
            throw new DomainException("INVALID_API_KEY", "The API key must be at most " + MAX_SECRET_LENGTH
                    + " characters");
        }
        return key;
    }

    private void audit(Actor actor, ProviderConnection c, RequestContext context, String operation,
                       List<String> changes) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.PROVIDER_CONNECTION_CHANGED, "PROVIDER_CONNECTION", String.valueOf(c.id()),
                AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(),
                Map.of("operation", operation, "changes", String.join(",", changes)), clock.instant()));
    }
}
