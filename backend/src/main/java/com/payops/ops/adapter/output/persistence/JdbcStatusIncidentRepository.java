package com.payops.ops.adapter.output.persistence;

import com.payops.ops.application.port.output.StatusIncidentRepository;
import com.payops.ops.domain.ComponentStatus;
import com.payops.ops.domain.StatusComponent;
import com.payops.ops.domain.StatusIncident;
import com.payops.ops.domain.StatusIncidentKind;
import com.payops.ops.domain.StatusIncidentState;
import com.payops.ops.domain.StatusUpdate;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Status items and their timelines. Platform-level tables: no tenant filter by design (see V22). */
@Component
@RequiredArgsConstructor
class JdbcStatusIncidentRepository implements StatusIncidentRepository {

    private final JdbcTemplate jdbc;

    private record Row(long id, UUID publicId, StatusIncidentKind kind, StatusIncidentState state,
                       ComponentStatus impact, String titleEn, String titleAr, Set<StatusComponent> components,
                       Instant scheduledStart, Instant scheduledEnd, Instant startedAt, Instant resolvedAt,
                       Long createdBy, Instant createdAt, Instant updatedAt, long version) {
    }

    @Override
    public StatusIncident save(StatusIncident i) {
        long id;
        if (i.id() == null) {
            id = jdbc.queryForObject("""
                    INSERT INTO status_incidents (public_id, kind, state, impact, title_en, title_ar, components,
                                                  scheduled_start, scheduled_end, started_at, resolved_at, created_by,
                                                  created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?::text[], ?, ?, ?, ?, ?, ?, ?)
                    RETURNING id
                    """, Long.class, i.publicId(), i.kind().name(), i.state().name(), i.impact().name(), i.titleEn(),
                    i.titleAr(), componentArray(i.components()), ts(i.scheduledStart()), ts(i.scheduledEnd()),
                    ts(i.startedAt()), ts(i.resolvedAt()), i.createdBy(), ts(i.createdAt()), ts(i.updatedAt()));
        } else {
            id = i.id();
            int changed = jdbc.update("""
                    UPDATE status_incidents SET state = ?, impact = ?, title_en = ?, title_ar = ?, components = ?::text[],
                           scheduled_start = ?, scheduled_end = ?, started_at = ?, resolved_at = ?, updated_at = ?,
                           version = version + 1
                    WHERE id = ? AND version = ?
                    """, i.state().name(), i.impact().name(), i.titleEn(), i.titleAr(), componentArray(i.components()),
                    ts(i.scheduledStart()), ts(i.scheduledEnd()), ts(i.startedAt()), ts(i.resolvedAt()),
                    ts(i.updatedAt()), id, i.version());
            if (changed == 0) {
                throw new OptimisticLockingFailureException("Status incident " + i.publicId() + " changed concurrently");
            }
        }
        for (StatusUpdate u : i.updates()) {
            if (u.id() == null) {
                jdbc.update("""
                        INSERT INTO status_incident_updates (incident_id, state, body_en, body_ar, created_by, created_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """, id, u.state().name(), u.bodyEn(), u.bodyAr(), u.createdBy(), ts(u.createdAt()));
            }
        }
        return load("WHERE id = ?", id).stream().findFirst().orElseThrow();
    }

    @Override
    public Optional<StatusIncident> findByPublicId(UUID publicId) {
        return load("WHERE public_id = ?", publicId).stream().findFirst();
    }

    @Override
    public List<StatusIncident> findOpenOrResolvedSince(Instant resolvedSince) {
        return load("WHERE resolved_at IS NULL OR resolved_at >= ? ORDER BY started_at DESC LIMIT 500",
                Timestamp.from(resolvedSince));
    }

    @Override
    public List<StatusIncident> findAll(int limit) {
        return load("ORDER BY (resolved_at IS NULL) DESC, started_at DESC LIMIT ?", limit);
    }

    private List<StatusIncident> load(String clause, Object... args) {
        List<Row> rows = jdbc.query("SELECT * FROM status_incidents " + clause, (rs, n) -> new Row(rs.getLong("id"),
                rs.getObject("public_id", UUID.class), StatusIncidentKind.valueOf(rs.getString("kind")),
                StatusIncidentState.valueOf(rs.getString("state")), ComponentStatus.valueOf(rs.getString("impact")),
                rs.getString("title_en"), rs.getString("title_ar"), components(rs.getArray("components")),
                instant(rs, "scheduled_start"), instant(rs, "scheduled_end"), instant(rs, "started_at"),
                instant(rs, "resolved_at"), (Long) rs.getObject("created_by"), instant(rs, "created_at"),
                instant(rs, "updated_at"), rs.getLong("version")), args);
        if (rows.isEmpty()) {
            return List.of();
        }
        Long[] ids = rows.stream().map(Row::id).toArray(Long[]::new);
        Map<Long, List<StatusUpdate>> updates = new HashMap<>();
        jdbc.query(connection -> {
            var statement = connection.prepareStatement(
                    "SELECT * FROM status_incident_updates WHERE incident_id = ANY (?) ORDER BY created_at, id");
            statement.setArray(1, connection.createArrayOf("bigint", ids));
            return statement;
        }, rs -> {
            updates.computeIfAbsent(rs.getLong("incident_id"), k -> new ArrayList<>()).add(new StatusUpdate(
                    rs.getLong("id"), StatusIncidentState.valueOf(rs.getString("state")), rs.getString("body_en"),
                    rs.getString("body_ar"), (Long) rs.getObject("created_by"), instant(rs, "created_at")));
        });
        return rows.stream().map(r -> new StatusIncident(r.id(), r.publicId(), r.kind(), r.state(), r.impact(),
                r.titleEn(), r.titleAr(), r.components(), r.scheduledStart(), r.scheduledEnd(), r.startedAt(),
                r.resolvedAt(), r.createdBy(), r.createdAt(), r.updatedAt(), r.version(),
                updates.getOrDefault(r.id(), List.of()))).toList();
    }

    /** PostgreSQL array literal; the values are enum names, so no quoting is needed. */
    private static String componentArray(Set<StatusComponent> components) {
        return components.stream().map(Enum::name).collect(Collectors.joining(",", "{", "}"));
    }

    private static Set<StatusComponent> components(Array array) throws SQLException {
        Set<StatusComponent> set = EnumSet.noneOf(StatusComponent.class);
        if (array != null) {
            Arrays.stream((String[]) array.getArray()).map(StatusComponent::valueOf).forEach(set::add);
        }
        return set;
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
