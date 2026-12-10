package com.payops.aml.adapter.output.persistence;

import com.payops.aml.application.port.output.AmlScanState;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;

@Component
@RequiredArgsConstructor
class JdbcAmlScanState implements AmlScanState {

    private final JdbcTemplate jdbc;

    @Override
    public Cursor load() {
        return jdbc.queryForObject("SELECT cursor_at, cursor_id FROM aml_scan_state WHERE id = 1",
                (rs, n) -> new Cursor(rs.getTimestamp("cursor_at").toInstant(), rs.getLong("cursor_id")));
    }

    @Override
    public void advance(Cursor cursor, int scanned, int alerts, Instant ranAt) {
        jdbc.update("""
                UPDATE aml_scan_state SET cursor_at = ?, cursor_id = ?, last_run_at = ?, last_scanned = ?, last_alerts = ?
                WHERE id = 1 AND (cursor_at, cursor_id) < (?, ?)
                """, Timestamp.from(cursor.at()), cursor.id(), Timestamp.from(ranAt), scanned, alerts,
                Timestamp.from(cursor.at()), cursor.id());
    }
}
