package com.payops.ops.adapter.output.persistence;

import com.payops.ops.application.port.output.ComponentOverrideRepository;
import com.payops.ops.domain.ComponentOverride;
import com.payops.ops.domain.ComponentStatus;
import com.payops.ops.domain.StatusComponent;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;

@Component
@RequiredArgsConstructor
class JdbcComponentOverrideRepository implements ComponentOverrideRepository {

    private static final RowMapper<ComponentOverride> ROW = (rs, n) -> new ComponentOverride(
            StatusComponent.valueOf(rs.getString("component")), ComponentStatus.valueOf(rs.getString("status")),
            rs.getString("reason_en"), rs.getString("reason_ar"), JdbcStatusIncidentRepository.instant(rs, "expires_at"),
            (Long) rs.getObject("set_by"), rs.getTimestamp("set_at").toInstant());

    private final JdbcTemplate jdbc;

    @Override
    public List<ComponentOverride> findAll() {
        return jdbc.query("SELECT * FROM status_component_overrides ORDER BY component", ROW);
    }

    @Override
    public void upsert(ComponentOverride o) {
        jdbc.update("""
                INSERT INTO status_component_overrides (component, status, reason_en, reason_ar, expires_at, set_by, set_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (component) DO UPDATE SET status = EXCLUDED.status, reason_en = EXCLUDED.reason_en,
                    reason_ar = EXCLUDED.reason_ar, expires_at = EXCLUDED.expires_at, set_by = EXCLUDED.set_by,
                    set_at = EXCLUDED.set_at
                """, o.component().name(), o.status().name(), o.reasonEn(), o.reasonAr(),
                o.expiresAt() == null ? null : Timestamp.from(o.expiresAt()), o.setBy(), Timestamp.from(o.setAt()));
    }

    @Override
    public boolean delete(StatusComponent component) {
        return jdbc.update("DELETE FROM status_component_overrides WHERE component = ?", component.name()) > 0;
    }
}
