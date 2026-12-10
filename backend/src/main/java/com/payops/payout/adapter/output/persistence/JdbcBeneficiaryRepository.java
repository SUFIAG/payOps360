package com.payops.payout.adapter.output.persistence;

import com.payops.payout.application.port.output.BeneficiaryRepository;
import com.payops.payout.domain.Beneficiary;
import com.payops.payout.domain.BeneficiaryScreeningStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.payops.payout.adapter.output.persistence.Sql.instant;
import static com.payops.payout.adapter.output.persistence.Sql.nullableLong;
import static com.payops.payout.adapter.output.persistence.Sql.ts;

@Component
@RequiredArgsConstructor
class JdbcBeneficiaryRepository implements BeneficiaryRepository {

    private final JdbcTemplate jdbc;

    static final RowMapper<Beneficiary> ROW = (rs, n) -> new Beneficiary(rs.getLong("id"),
            rs.getLong("organization_id"), rs.getString("name"), rs.getString("iban"), rs.getString("country"),
            rs.getString("currency"), rs.getString("bank_code"), rs.getString("bank_name"), rs.getString("email"),
            rs.getString("reference"), BeneficiaryScreeningStatus.valueOf(rs.getString("screening_status")),
            rs.getString("screening_detail"), instant(rs, "screened_at"), rs.getString("reviewed_by_email"),
            instant(rs, "reviewed_at"), rs.getString("review_note"), rs.getBoolean("active"),
            nullableLong(rs, "created_by"), instant(rs, "created_at"), instant(rs, "updated_at"),
            rs.getLong("version"));

    @Override
    public Beneficiary insert(Beneficiary b) {
        Long id = jdbc.queryForObject("""
                INSERT INTO payout_beneficiaries (organization_id, name, iban, country, currency, bank_code, bank_name,
                       email, reference, screening_status, screening_detail, screened_at, active, created_by,
                       created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class, b.organizationId(), b.name(), b.iban(), b.country(), b.currency(), b.bankCode(),
                b.bankName(), b.email(), b.reference(), b.screeningStatus().name(), b.screeningDetail(),
                ts(b.screenedAt()), b.active(), b.createdBy(), ts(b.createdAt()), ts(b.updatedAt()));
        return findById(b.organizationId(), id).orElseThrow();
    }

    @Override
    public Beneficiary update(Beneficiary b) {
        int rows = jdbc.update("""
                UPDATE payout_beneficiaries SET name = ?, country = ?, currency = ?, email = ?, reference = ?,
                       screening_status = ?, screening_detail = ?, screened_at = ?, reviewed_by_email = ?,
                       reviewed_at = ?, review_note = ?, active = ?, updated_at = ?, version = version + 1
                WHERE organization_id = ? AND id = ? AND version = ?
                """, b.name(), b.country(), b.currency(), b.email(), b.reference(), b.screeningStatus().name(),
                b.screeningDetail(), ts(b.screenedAt()), b.reviewedByEmail(), ts(b.reviewedAt()), b.reviewNote(),
                b.active(), ts(b.updatedAt()), b.organizationId(), b.id(), b.version());
        if (rows != 1) {
            throw new OptimisticLockingFailureException("Beneficiary " + b.id() + " was modified concurrently");
        }
        return findById(b.organizationId(), b.id()).orElseThrow();
    }

    @Override
    public Optional<Beneficiary> findById(long organizationId, long id) {
        return jdbc.query("SELECT * FROM payout_beneficiaries WHERE organization_id = ? AND id = ?", ROW,
                organizationId, id).stream().findFirst();
    }

    @Override
    public Optional<Beneficiary> findActiveByIban(long organizationId, String iban) {
        return jdbc.query("SELECT * FROM payout_beneficiaries WHERE organization_id = ? AND iban = ? AND active",
                ROW, organizationId, iban).stream().findFirst();
    }

    @Override
    public PageResult<Beneficiary> search(long organizationId, String query, BeneficiaryScreeningStatus status,
                                          boolean includeArchived, PageQuery page) {
        StringBuilder where = new StringBuilder(" WHERE organization_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(organizationId);
        if (!includeArchived) {
            where.append(" AND active");
        }
        if (status != null) {
            where.append(" AND screening_status = ?");
            args.add(status.name());
        }
        if (query != null) {
            String like = "%" + query.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
                    .replace("_", "\\_") + "%";
            where.append(" AND (lower(name) LIKE ? OR lower(iban) LIKE ? OR lower(coalesce(reference, '')) LIKE ?)");
            String compactLike = "%" + query.replace(" ", "").toLowerCase(Locale.ROOT) + "%";
            args.add(like);
            args.add(compactLike);
            args.add(like);
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM payout_beneficiaries" + where, Long.class,
                args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(page.size());
        pageArgs.add((long) page.page() * page.size());
        List<Beneficiary> items = jdbc.query("SELECT * FROM payout_beneficiaries" + where
                + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", ROW, pageArgs.toArray());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public long countPendingReview(long organizationId) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM payout_beneficiaries WHERE organization_id = ? "
                + "AND active AND screening_status = 'PENDING_REVIEW'", Long.class, organizationId);
        return count == null ? 0 : count;
    }
}
