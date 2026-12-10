package com.payops.screening.adapter.output.persistence;

import com.payops.screening.application.port.output.SanctionsRepository;
import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.ListVersion;
import com.payops.screening.domain.NameNormalizer;
import com.payops.screening.domain.SanctionsEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcSanctionsRepository implements SanctionsRepository {

    private static final int BATCH = 1000;

    private static final RowMapper<ListVersion> VERSION = (rs, n) -> new ListVersion(rs.getLong("id"),
            ListSource.valueOf(rs.getString("source")), rs.getTimestamp("fetched_at").toInstant(),
            rs.getInt("entry_count"), rs.getString("sha256"), ListVersion.Status.valueOf(rs.getString("status")),
            rs.getString("message"));

    private static final RowMapper<SanctionsEntry> ENTRY = (rs, n) -> new SanctionsEntry(
            ListSource.valueOf(rs.getString("list_source")), rs.getString("list_ref"),
            EntryType.valueOf(rs.getString("entry_type")), rs.getString("primary_name"),
            strings(rs, "aliases"), strings(rs, "countries"));

    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public void replaceEntries(ListVersion version, List<SanctionsEntry> entries) {
        Timestamp loadedAt = Timestamp.from(version.fetchedAt());
        jdbc.update("DELETE FROM sanctions_entries WHERE list_source = ?", version.source().name());
        jdbc.batchUpdate("""
                INSERT INTO sanctions_entries (list_source, list_ref, entry_type, primary_name, normalized_name,
                                               aliases, countries, loaded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, entries, BATCH, (ps, e) -> {
            ps.setString(1, e.listSource().name());
            ps.setString(2, e.listRef());
            ps.setString(3, e.entryType().name());
            ps.setString(4, e.primaryName());
            ps.setString(5, NameNormalizer.normalize(e.primaryName()));
            ps.setArray(6, ps.getConnection().createArrayOf("text", e.aliases().toArray()));
            ps.setArray(7, ps.getConnection().createArrayOf("text", e.countries().toArray()));
            ps.setTimestamp(8, loadedAt);
        });
        recordVersion(version);
    }

    @Override
    public void recordVersion(ListVersion v) {
        jdbc.update("""
                INSERT INTO sanctions_list_versions (source, fetched_at, entry_count, sha256, status, message)
                VALUES (?, ?, ?, ?, ?, ?)
                """, v.source().name(), Timestamp.from(v.fetchedAt()), v.entryCount(), v.sha256(), v.status().name(),
                v.message());
    }

    @Override
    public int countEntries(ListSource source) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM sanctions_entries WHERE list_source = ?",
                Integer.class, source.name());
        return count == null ? 0 : count;
    }

    @Override
    public Optional<ListVersion> latestVersion(ListSource source) {
        return jdbc.query("SELECT * FROM sanctions_list_versions WHERE source = ? ORDER BY id DESC LIMIT 1",
                VERSION, source.name()).stream().findFirst();
    }

    @Override
    public Optional<ListVersion> lastApplied(ListSource source) {
        return jdbc.query("""
                SELECT * FROM sanctions_list_versions WHERE source = ? AND status = 'APPLIED' ORDER BY id DESC LIMIT 1
                """, VERSION, source.name()).stream().findFirst();
    }

    @Override
    public long latestAppliedVersionId() {
        Long id = jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM sanctions_list_versions WHERE status = 'APPLIED'",
                Long.class);
        return id == null ? 0 : id;
    }

    @Override
    public List<SanctionsEntry> loadAll() {
        return jdbc.query("""
                SELECT list_source, list_ref, entry_type, primary_name, aliases, countries
                FROM sanctions_entries ORDER BY id
                """, ENTRY);
    }

    private static List<String> strings(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        if (array == null) {
            return List.of();
        }
        try {
            return Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
        } finally {
            array.free();
        }
    }
}
