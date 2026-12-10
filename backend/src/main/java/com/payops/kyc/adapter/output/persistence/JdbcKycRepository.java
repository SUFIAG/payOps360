package com.payops.kyc.adapter.output.persistence;

import com.payops.shared.application.MerchantEventPublisher;
import java.util.LinkedHashMap;
import java.util.Map;
import com.payops.kyc.application.port.input.KycUseCase.Filter;
import com.payops.kyc.application.port.output.KycRepository;
import com.payops.kyc.domain.KycEvent;
import com.payops.kyc.domain.KycProfile;
import com.payops.kyc.domain.KycStatus;
import com.payops.kyc.domain.PartyType;
import com.payops.kyc.domain.RiskLevel;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
class JdbcKycRepository implements KycRepository {

    private final JdbcTemplate jdbc;
    private final MerchantEventPublisher merchantEvents;

    @Override
    public KycProfile insert(KycProfile p) {
        Long id = jdbc.queryForObject("""
                INSERT INTO kyc_profiles (organization_id, customer_ref, party_type, full_name, country, date_of_birth,
                       registration_no, status, risk_level, risk_reasons, pep_match, sanctions_match, screening_detail,
                       last_screened_at, created_by_email, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::text[], ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, p.organizationId(), p.customerRef(), p.partyType().name(), p.fullName(), p.country(),
                p.dateOfBirth(), p.registrationNo(), p.status().name(), p.riskLevel().name(), array(p.riskReasons()),
                p.pepMatch(), p.sanctionsMatch(), p.screeningDetail(), ts(p.lastScreenedAt()), p.createdByEmail(),
                ts(p.createdAt()), ts(p.updatedAt()));
        KycProfile result = find(p.organizationId(), id).orElseThrow();
        emit(result);
        return result;
    }

    @Override
    public KycProfile update(KycProfile p) {
        int n = jdbc.update("""
                UPDATE kyc_profiles SET party_type = ?, full_name = ?, country = ?, date_of_birth = ?,
                       registration_no = ?, status = ?, risk_level = ?, risk_reasons = ?::text[], pep_match = ?,
                       sanctions_match = ?, screening_detail = ?, last_screened_at = ?, provider = ?, provider_ref = ?,
                       provider_status = ?, decided_by_email = ?, decision_note = ?, verified_at = ?,
                       next_review_at = ?, updated_at = ?, version = version + 1
                WHERE organization_id = ? AND id = ? AND version = ?
                """, p.partyType().name(), p.fullName(), p.country(), p.dateOfBirth(), p.registrationNo(),
                p.status().name(), p.riskLevel().name(), array(p.riskReasons()), p.pepMatch(), p.sanctionsMatch(),
                p.screeningDetail(), ts(p.lastScreenedAt()), p.provider(), p.providerRef(), p.providerStatus(),
                p.decidedByEmail(), p.decisionNote(), ts(p.verifiedAt()), ts(p.nextReviewAt()), ts(p.updatedAt()),
                p.organizationId(), p.id(), p.version());
        if (n == 0) {
            throw new ConflictException("KYC_CONCURRENT_UPDATE", "The profile changed meanwhile; reload and retry");
        }
        KycProfile result = find(p.organizationId(), p.id()).orElseThrow();
        emit(result);
        return result;
    }

    @Override
    public Optional<KycProfile> find(long organizationId, long id) {
        return jdbc.query("SELECT * FROM kyc_profiles WHERE organization_id = ? AND id = ?", (rs, n) -> map(rs),
                organizationId, id).stream().findFirst();
    }

    @Override
    public Optional<KycProfile> findByCustomer(long organizationId, String customerRef) {
        return jdbc.query("SELECT * FROM kyc_profiles WHERE organization_id = ? AND customer_ref = ?",
                (rs, n) -> map(rs), organizationId, customerRef).stream().findFirst();
    }

    @Override
    public PageResult<KycProfile> search(long organizationId, Filter f, PageQuery page) {
        StringBuilder where = new StringBuilder(" WHERE organization_id = ?");
        List<Object> args = new ArrayList<>(List.of(organizationId));
        if (f.status() != null) {
            where.append(" AND status = ?");
            args.add(f.status().name());
        }
        if (f.risk() != null) {
            where.append(" AND risk_level = ?");
            args.add(f.risk().name());
        }
        if (f.query() != null && !f.query().isBlank()) {
            where.append(" AND (customer_ref ILIKE ? ESCAPE '\\' OR full_name ILIKE ? ESCAPE '\\')");
            String like = "%" + f.query().trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            args.add(like);
            args.add(like);
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM kyc_profiles" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(page.size());
        pageArgs.add((long) page.page() * page.size());
        List<KycProfile> items = jdbc.query("SELECT * FROM kyc_profiles" + where
                + " ORDER BY updated_at DESC, id DESC LIMIT ? OFFSET ?", (rs, n) -> map(rs), pageArgs.toArray());
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public void addEvent(long organizationId, long profileId, String type, KycStatus from, KycStatus to, String actor,
                         String note) {
        jdbc.update("""
                INSERT INTO kyc_events (organization_id, profile_id, type, from_status, to_status, actor, note)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, organizationId, profileId, type, from == null ? null : from.name(), to == null ? null : to.name(),
                actor, note == null || note.length() <= 1000 ? note : note.substring(0, 1000));
    }

    @Override
    public List<KycEvent> events(long organizationId, long profileId) {
        return jdbc.query("SELECT * FROM kyc_events WHERE organization_id = ? AND profile_id = ? ORDER BY id",
                (rs, n) -> new KycEvent(rs.getLong("id"), rs.getString("type"), status(rs, "from_status"),
                        status(rs, "to_status"), rs.getString("actor"), rs.getString("note"),
                        rs.getTimestamp("occurred_at").toInstant()), organizationId, profileId);
    }

    @Override
    public List<KycProfile> dueForExpiry(Instant now, int limit) {
        return jdbc.query("SELECT * FROM kyc_profiles WHERE status = 'VERIFIED' AND next_review_at < ? "
                + "ORDER BY next_review_at LIMIT ?", (rs, n) -> map(rs), ts(now), limit);
    }

    @Override
    public List<KycProfile> staleScreening(Instant before, int limit) {
        return jdbc.query("SELECT * FROM kyc_profiles WHERE status IN ('PENDING', 'VERIFIED') "
                + "AND (last_screened_at IS NULL OR last_screened_at < ?) ORDER BY last_screened_at NULLS FIRST, id "
                + "LIMIT ?", (rs, n) -> map(rs), ts(before), limit);
    }

    @Override
    public Optional<Long> organizationForEndpoint(UUID endpointId) {
        return jdbc.query("SELECT organization_id FROM kyc_settings WHERE endpoint_id = ?", (rs, n) -> rs.getLong(1),
                endpointId).stream().findFirst();
    }

    @Override
    public Optional<Settings> settings(long organizationId) {
        return jdbc.query("SELECT endpoint_id, secret_enc FROM kyc_settings WHERE organization_id = ?",
                (rs, n) -> new Settings(rs.getObject("endpoint_id", UUID.class), rs.getString("secret_enc")),
                organizationId).stream().findFirst();
    }

    @Override
    public void saveSettings(long organizationId, UUID endpointId, String secretEncrypted) {
        jdbc.update("""
                INSERT INTO kyc_settings (organization_id, endpoint_id, secret_enc, rotated_at) VALUES (?, ?, ?, now())
                ON CONFLICT (organization_id) DO UPDATE SET secret_enc = EXCLUDED.secret_enc, rotated_at = now()
                """, organizationId, endpointId, secretEncrypted);
    }

    @Override
    public boolean recordWebhookEvent(long organizationId, String eventId) {
        return jdbc.update("INSERT INTO kyc_webhook_events (organization_id, event_id) VALUES (?, ?) "
                + "ON CONFLICT DO NOTHING", organizationId, eventId) == 1;
    }

    // ------------------------------------------------------------------ mapping

    private static KycProfile map(ResultSet rs) throws SQLException {
        Array reasons = rs.getArray("risk_reasons");
        return new KycProfile(rs.getLong("id"), rs.getLong("organization_id"), rs.getString("customer_ref"),
                PartyType.valueOf(rs.getString("party_type")), rs.getString("full_name"), rs.getString("country"),
                rs.getObject("date_of_birth", LocalDate.class), rs.getString("registration_no"),
                KycStatus.valueOf(rs.getString("status")), RiskLevel.valueOf(rs.getString("risk_level")),
                reasons == null ? List.of() : Arrays.asList((String[]) reasons.getArray()), rs.getBoolean("pep_match"),
                rs.getBoolean("sanctions_match"), rs.getString("screening_detail"), instant(rs, "last_screened_at"),
                rs.getString("provider"), rs.getString("provider_ref"), rs.getString("provider_status"),
                rs.getString("created_by_email"), rs.getString("decided_by_email"), rs.getString("decision_note"),
                instant(rs, "verified_at"), instant(rs, "next_review_at"), instant(rs, "created_at"),
                instant(rs, "updated_at"), rs.getLong("version"));
    }

    private static KycStatus status(ResultSet rs, String column) throws SQLException {
        String v = rs.getString(column);
        return v == null ? null : KycStatus.valueOf(v);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    /** Postgres array literal; values are fixed reason codes without quotes or commas. */
    private static String array(List<String> values) {
        return "{" + String.join(",", values) + "}";
    }

    private void emit(KycProfile p) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("profileId", p.id());
        data.put("customerRef", p.customerRef());
        data.put("status", p.status().name());
        data.put("riskLevel", p.riskLevel() == null ? null : p.riskLevel().name());
        data.put("nextReviewAt", p.nextReviewAt() == null ? null : p.nextReviewAt().toString());
        data.put("updatedAt", String.valueOf(p.updatedAt()));
        merchantEvents.publish(p.organizationId(), "kyc_profile.updated", p.customerRef(), data);
    }
}
