package com.payops.notification.adapter.output.persistence;

import com.payops.identity.application.port.output.SecretCipher;
import com.payops.notification.application.port.output.MerchantWebhookRepository;
import com.payops.notification.domain.WebhookDelivery;
import com.payops.notification.domain.WebhookEndpoint;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Outbound webhooks. Plain JDBC on the caller's connection, so event inserts join the business transaction. */
@Component
@RequiredArgsConstructor
class JdbcMerchantWebhookRepository implements MerchantWebhookRepository {

    private static final String ENDPOINT_COLUMNS = "id, public_id, organization_id, url, description, event_types, "
            + "secret_encrypted, active, created_at, updated_at";
    private static final String DELIVERY_SELECT = "SELECT d.id, d.public_id, d.organization_id, d.endpoint_id, "
            + "w.public_id AS endpoint_public_id, e.public_id AS event_public_id, e.event_type, e.subject_reference, "
            + "e.payload::text AS payload, e.created_at AS event_created_at, d.status, d.attempts, d.next_attempt_at, "
            + "d.last_status_code, d.last_error, d.created_at, d.delivered_at FROM webhook_deliveries d "
            + "JOIN merchant_events e ON e.id = d.event_id JOIN webhook_endpoints w ON w.id = d.endpoint_id ";
    private static final RowMapper<WebhookDelivery> DELIVERY = (rs, i) -> new WebhookDelivery(rs.getLong("id"),
            rs.getObject("public_id", UUID.class), rs.getLong("organization_id"), rs.getLong("endpoint_id"),
            rs.getObject("endpoint_public_id", UUID.class), rs.getObject("event_public_id", UUID.class),
            rs.getString("event_type"), rs.getString("subject_reference"), rs.getString("payload"),
            instant(rs, "event_created_at"), rs.getString("status"), rs.getInt("attempts"),
            instant(rs, "next_attempt_at"), (Integer) rs.getObject("last_status_code"), rs.getString("last_error"),
            instant(rs, "created_at"), instant(rs, "delivered_at"));

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final ObjectMapper objectMapper;

    private final RowMapper<WebhookEndpoint> endpointMapper = (rs, i) -> new WebhookEndpoint(rs.getLong("id"),
            rs.getObject("public_id", UUID.class), rs.getLong("organization_id"), rs.getString("url"),
            rs.getString("description"), strings(rs.getArray("event_types")),
            decrypt(rs.getString("secret_encrypted")), rs.getBoolean("active"), instant(rs, "created_at"),
            instant(rs, "updated_at"));

    @Override
    public WebhookEndpoint saveEndpoint(WebhookEndpoint e) {
        String types = "{" + String.join(",", e.eventTypes()) + "}";
        if (e.id() == null) {
            Long id = jdbc.queryForObject("INSERT INTO webhook_endpoints (public_id, organization_id, url, description, "
                            + "event_types, secret_encrypted, active, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?::text[], ?, ?, ?, ?) RETURNING id", Long.class, e.publicId(),
                    e.organizationId(), e.url(), e.description(), types, cipher.encrypt(e.secret()), e.active(),
                    Timestamp.from(e.createdAt()), Timestamp.from(e.updatedAt()));
            return new WebhookEndpoint(id, e.publicId(), e.organizationId(), e.url(), e.description(), e.eventTypes(),
                    e.secret(), e.active(), e.createdAt(), e.updatedAt());
        }
        jdbc.update("UPDATE webhook_endpoints SET url = ?, description = ?, event_types = ?::text[], "
                        + "secret_encrypted = ?, active = ?, updated_at = ? WHERE id = ?", e.url(), e.description(), types,
                cipher.encrypt(e.secret()), e.active(), Timestamp.from(e.updatedAt()), e.id());
        return e;
    }

    @Override
    public List<WebhookEndpoint> endpoints(long organizationId) {
        return jdbc.query("SELECT " + ENDPOINT_COLUMNS + " FROM webhook_endpoints WHERE organization_id = ? "
                + "ORDER BY created_at", endpointMapper, organizationId);
    }

    @Override
    public Optional<WebhookEndpoint> endpoint(long organizationId, UUID publicId) {
        return jdbc.query("SELECT " + ENDPOINT_COLUMNS + " FROM webhook_endpoints WHERE organization_id = ? "
                + "AND public_id = ?", endpointMapper, organizationId, publicId).stream().findFirst();
    }

    @Override
    public Optional<WebhookEndpoint> endpointById(long id) {
        return jdbc.query("SELECT " + ENDPOINT_COLUMNS + " FROM webhook_endpoints WHERE id = ?", endpointMapper, id)
                .stream().findFirst();
    }

    @Override
    public void deleteEndpoint(long id) {
        jdbc.update("DELETE FROM webhook_endpoints WHERE id = ?", id);
    }

    @Override
    public boolean anySubscriber(long organizationId, String eventType) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM webhook_endpoints "
                + "WHERE organization_id = ? AND active AND ? = ANY (event_types))", Boolean.class, organizationId,
                eventType));
    }

    @Override
    public int recordEvent(long organizationId, UUID eventId, String eventType, String subjectReference,
                           Map<String, Object> envelope, Instant now) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(envelope);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Event data is not serialisable", e);
        }
        Timestamp at = Timestamp.from(now);
        Long id = jdbc.queryForObject("INSERT INTO merchant_events (public_id, organization_id, event_type, "
                        + "subject_reference, payload, created_at) VALUES (?, ?, ?, ?, ?::jsonb, ?) RETURNING id",
                Long.class, eventId, organizationId, eventType, truncate(subjectReference, 80), payload, at);
        return jdbc.update("INSERT INTO webhook_deliveries (public_id, organization_id, event_id, endpoint_id, status, "
                        + "next_attempt_at, created_at) SELECT gen_random_uuid(), ?, ?, w.id, 'PENDING', ?, ? "
                        + "FROM webhook_endpoints w WHERE w.organization_id = ? AND w.active AND ? = ANY (w.event_types)",
                organizationId, id, at, at, organizationId, eventType);
    }

    @Override
    public List<WebhookDelivery> dueDeliveries(Instant now, int limit) {
        return jdbc.query(DELIVERY_SELECT + "WHERE d.status = 'PENDING' AND d.next_attempt_at <= ? AND w.active "
                + "ORDER BY d.next_attempt_at, d.id LIMIT ?", DELIVERY, Timestamp.from(now), limit);
    }

    @Override
    public List<WebhookDelivery> deliveries(long organizationId, long endpointId, int limit) {
        return jdbc.query(DELIVERY_SELECT + "WHERE d.organization_id = ? AND d.endpoint_id = ? "
                + "ORDER BY d.created_at DESC, d.id DESC LIMIT ?", DELIVERY, organizationId, endpointId, limit);
    }

    @Override
    public Optional<WebhookDelivery> delivery(long organizationId, UUID publicId) {
        return jdbc.query(DELIVERY_SELECT + "WHERE d.organization_id = ? AND d.public_id = ?", DELIVERY,
                organizationId, publicId).stream().findFirst();
    }

    @Override
    public void markDelivered(long deliveryId, int statusCode, Instant now) {
        jdbc.update("UPDATE webhook_deliveries SET status = 'DELIVERED', attempts = attempts + 1, last_status_code = ?, "
                + "last_error = NULL, delivered_at = ? WHERE id = ?", statusCode, Timestamp.from(now), deliveryId);
    }

    @Override
    public void markFailed(long deliveryId, Integer statusCode, String error, Instant nextAttemptAt, boolean dead) {
        jdbc.update("UPDATE webhook_deliveries SET attempts = attempts + 1, last_status_code = ?, last_error = ?, "
                        + "next_attempt_at = ?, status = ? WHERE id = ?", statusCode, truncate(error, 500),
                Timestamp.from(nextAttemptAt), dead ? "DEAD" : "PENDING", deliveryId);
    }

    @Override
    public void requeue(long deliveryId, Instant now) {
        jdbc.update("UPDATE webhook_deliveries SET status = 'PENDING', attempts = 0, next_attempt_at = ? "
                + "WHERE id = ? AND status <> 'DELIVERED'", Timestamp.from(now), deliveryId);
    }

    private String decrypt(String value) {
        return value == null ? null : cipher.decrypt(value);
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
