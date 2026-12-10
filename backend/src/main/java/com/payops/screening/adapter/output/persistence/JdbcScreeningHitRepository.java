package com.payops.screening.adapter.output.persistence;

import com.payops.screening.application.port.output.ScreeningHitRepository;
import com.payops.screening.domain.HitStatus;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.ScreeningHit;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcScreeningHitRepository implements ScreeningHitRepository {

    private static final RowMapper<ScreeningHit> HIT = (rs, n) -> new ScreeningHit(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getString("payment_reference"), rs.getString("screened_name"),
            rs.getString("screened_country"), ListSource.valueOf(rs.getString("list_source")),
            rs.getString("list_ref"), rs.getString("matched_name"), rs.getBigDecimal("score"),
            HitStatus.valueOf(rs.getString("status")), rs.getString("reviewed_by"), rs.getString("review_note"),
            rs.getTimestamp("reviewed_at") == null ? null : rs.getTimestamp("reviewed_at").toInstant(),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    @Override
    public void saveAll(List<ScreeningHit> hits) {
        jdbc.batchUpdate("""
                INSERT INTO screening_hits (organization_id, payment_reference, screened_name, screened_country,
                                            list_source, list_ref, matched_name, score, status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, hits, hits.size(), (ps, h) -> {
            ps.setLong(1, h.organizationId());
            ps.setString(2, h.paymentReference());
            ps.setString(3, h.screenedName());
            ps.setString(4, h.screenedCountry());
            ps.setString(5, h.listSource().name());
            ps.setString(6, h.listRef());
            ps.setString(7, h.matchedName());
            ps.setBigDecimal(8, h.score());
            ps.setString(9, h.status().name());
            ps.setTimestamp(10, Timestamp.from(h.createdAt()));
        });
    }

    @Override
    public Optional<ScreeningHit> find(long organizationId, long id) {
        return jdbc.query("SELECT * FROM screening_hits WHERE organization_id = ? AND id = ?", HIT, organizationId, id)
                .stream().findFirst();
    }

    @Override
    public PageResult<ScreeningHit> search(long organizationId, HitStatus status, PageQuery page) {
        String filter = status == null ? "" : " AND status = '" + status.name() + "'";
        Long total = jdbc.queryForObject("SELECT count(*) FROM screening_hits WHERE organization_id = ?" + filter,
                Long.class, organizationId);
        List<ScreeningHit> items = jdbc.query("SELECT * FROM screening_hits WHERE organization_id = ?" + filter
                        + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", HIT, organizationId, page.size(),
                (long) page.page() * page.size());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public boolean decide(long organizationId, long id, HitStatus decision, String reviewer, String note, Instant at) {
        return jdbc.update("""
                UPDATE screening_hits SET status = ?, reviewed_by = ?, review_note = ?, reviewed_at = ?
                WHERE organization_id = ? AND id = ? AND status = 'OPEN'
                """, decision.name(), reviewer, note, Timestamp.from(at), organizationId, id) == 1;
    }

    @Override
    public long countUnresolved(long organizationId, String paymentReference) {
        Long count = jdbc.queryForObject("""
                SELECT count(*) FROM screening_hits
                WHERE organization_id = ? AND payment_reference = ? AND status IN ('OPEN', 'CONFIRMED')
                """, Long.class, organizationId, paymentReference);
        return count == null ? 0 : count;
    }
}
