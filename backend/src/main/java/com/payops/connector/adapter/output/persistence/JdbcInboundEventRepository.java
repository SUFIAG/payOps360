package com.payops.connector.adapter.output.persistence;

import com.payops.connector.application.port.output.InboundEventRepository;
import com.payops.connector.domain.InboundEvent;
import com.payops.connector.domain.WebhookEventStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcInboundEventRepository implements InboundEventRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<InboundEvent> ROW = (rs, n) -> new InboundEvent(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getLong("connection_id"), rs.getString("external_event_id"),
            rs.getString("event_type"), rs.getString("payload_sha256"),
            WebhookEventStatus.valueOf(rs.getString("status")), rs.getString("detail"),
            rs.getTimestamp("received_at").toInstant());

    @Override
    public boolean claim(InboundEvent e) {
        return jdbc.update("""
                INSERT INTO inbound_webhook_events (organization_id, connection_id, external_event_id, event_type,
                                                    payload_sha256, status, detail, received_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (connection_id, external_event_id) DO NOTHING
                """, e.organizationId(), e.connectionId(), e.externalEventId(), e.eventType(), e.payloadSha256(),
                e.status().name(), e.detail(), Timestamp.from(e.receivedAt())) == 1;
    }

    @Override
    public void complete(long connectionId, String externalEventId, WebhookEventStatus status, String detail) {
        jdbc.update("""
                UPDATE inbound_webhook_events SET status = ?, detail = ?
                WHERE connection_id = ? AND external_event_id = ?
                """, status.name(), detail == null || detail.length() <= 500 ? detail : detail.substring(0, 500),
                connectionId, externalEventId);
    }

    @Override
    public List<InboundEvent> recent(long organizationId, long connectionId, int limit) {
        return jdbc.query("""
                SELECT * FROM inbound_webhook_events WHERE organization_id = ? AND connection_id = ?
                ORDER BY received_at DESC, id DESC LIMIT ?
                """, ROW, organizationId, connectionId, limit);
    }

    @Override
    public Map<WebhookEventStatus, Long> countsSince(long organizationId, long connectionId, Instant since) {
        Map<WebhookEventStatus, Long> counts = new EnumMap<>(WebhookEventStatus.class);
        jdbc.query("""
                SELECT status, count(*) AS n FROM inbound_webhook_events
                WHERE organization_id = ? AND connection_id = ? AND received_at >= ?
                GROUP BY status
                """, rs -> {
            counts.put(WebhookEventStatus.valueOf(rs.getString("status")), rs.getLong("n"));
        }, organizationId, connectionId, Timestamp.from(since));
        return counts;
    }

    @Override
    public Optional<Instant> lastReceived(long organizationId, long connectionId) {
        Timestamp last = jdbc.queryForObject("""
                SELECT max(received_at) FROM inbound_webhook_events WHERE organization_id = ? AND connection_id = ?
                """, Timestamp.class, organizationId, connectionId);
        return Optional.ofNullable(last).map(Timestamp::toInstant);
    }
}
