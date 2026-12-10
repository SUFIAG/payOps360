package com.payops.fraud.adapter.output.persistence;

import com.payops.fraud.application.port.output.FraudListRepository;
import com.payops.fraud.domain.FraudListEntry;
import com.payops.fraud.domain.ListKind;
import com.payops.fraud.domain.ListType;
import com.payops.shared.domain.ConflictException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcFraudListRepository implements FraudListRepository {

    private static final RowMapper<FraudListEntry> ENTRY = (rs, n) -> new FraudListEntry(rs.getLong("id"),
            rs.getLong("organization_id"), ListType.valueOf(rs.getString("list_type")),
            ListKind.valueOf(rs.getString("kind")), rs.getString("value"), rs.getString("note"),
            rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(),
            rs.getString("created_by"), rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    @Override
    public List<FraudListEntry> all(long organizationId) {
        return jdbc.query("""
                SELECT * FROM fraud_list_entries WHERE organization_id = ?
                ORDER BY list_type, kind, value
                """, ENTRY, organizationId);
    }

    @Override
    public List<FraudListEntry> active(long organizationId, Instant now) {
        return jdbc.query("""
                SELECT * FROM fraud_list_entries
                WHERE organization_id = ? AND (expires_at IS NULL OR expires_at > ?)
                """, ENTRY, organizationId, Timestamp.from(now));
    }

    @Override
    public Optional<FraudListEntry> find(long organizationId, long id) {
        return jdbc.query("SELECT * FROM fraud_list_entries WHERE organization_id = ? AND id = ?", ENTRY,
                organizationId, id).stream().findFirst();
    }

    @Override
    public FraudListEntry insert(FraudListEntry e) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        try {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO fraud_list_entries (organization_id, list_type, kind, value, note, expires_at,
                                                        created_by, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """, new String[]{"id"});
                ps.setLong(1, e.organizationId());
                ps.setString(2, e.listType().name());
                ps.setString(3, e.kind().name());
                ps.setString(4, e.value());
                ps.setString(5, e.note());
                ps.setTimestamp(6, e.expiresAt() == null ? null : Timestamp.from(e.expiresAt()));
                ps.setString(7, e.createdBy());
                ps.setTimestamp(8, Timestamp.from(e.createdAt()));
                return ps;
            }, keys);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException("LIST_ENTRY_EXISTS", "This value is already on the " + e.listType()
                    + " list");
        }
        long id = Objects.requireNonNull(keys.getKey()).longValue();
        return new FraudListEntry(id, e.organizationId(), e.listType(), e.kind(), e.value(), e.note(), e.expiresAt(),
                e.createdBy(), e.createdAt());
    }

    @Override
    public boolean delete(long organizationId, long id) {
        return jdbc.update("DELETE FROM fraud_list_entries WHERE organization_id = ? AND id = ?",
                organizationId, id) == 1;
    }
}
