package com.payops.billing.adapter.output.persistence;

import com.payops.billing.application.port.input.InvoiceUseCase.RevenueMonth;
import com.payops.billing.application.port.output.InvoiceRepository;
import com.payops.billing.domain.BillingProfile;
import com.payops.billing.domain.Invoice;
import com.payops.billing.domain.Statement;
import com.payops.billing.domain.ZatcaDocument;
import com.payops.billing.domain.ZatcaEgs;
import com.payops.billing.domain.ZatcaEnvironment;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcInvoiceRepository implements InvoiceRepository, com.payops.billing.application.port.output.ZatcaRepository {

    private static final TypeReference<List<Statement.Line>> LINES = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    @Override
    public long nextNumber(String series) {
        Long value = jdbc.queryForObject("""
                INSERT INTO invoice_counters (series, last_value) VALUES (?, 1)
                ON CONFLICT (series) DO UPDATE SET last_value = invoice_counters.last_value + 1
                RETURNING last_value
                """, Long.class, series);
        return value == null ? 1 : value;
    }

    @Override
    public Invoice insert(Invoice i) {
        Long id = jdbc.queryForObject("""
                INSERT INTO invoices (organization_id, number, kind, invoice_type, status, period_month,
                       original_invoice_id, currency, subtotal_minor, vat_minor, total_minor, lines, seller, buyer,
                       issued_at, supply_date, due_date, qr_tlv, void_reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, i.organizationId(), i.number(), i.kind().name(), i.invoiceType().name(),
                i.status().name(), Date.valueOf(i.period().atDay(1)), i.originalInvoiceId(), i.currency(),
                i.subtotalMinor(), i.vatMinor(), i.totalMinor(), json.writeValueAsString(i.lines()),
                json.writeValueAsString(i.seller()), json.writeValueAsString(i.buyer()), Timestamp.from(i.issuedAt()),
                Date.valueOf(i.supplyDate()), Date.valueOf(i.dueDate()), i.qrTlv(), i.voidReason());
        return findAny(id).orElseThrow();
    }

    @Override
    public Optional<Invoice> find(long organizationId, long id) {
        return jdbc.query("SELECT * FROM invoices WHERE organization_id = ? AND id = ?", (rs, n) -> map(rs),
                organizationId, id).stream().findFirst();
    }

    @Override
    public Optional<Invoice> findAny(long id) {
        return jdbc.query("SELECT * FROM invoices WHERE id = ?", (rs, n) -> map(rs), id).stream().findFirst();
    }

    @Override
    public List<Invoice> list(long organizationId) {
        return jdbc.query("SELECT * FROM invoices WHERE organization_id = ? ORDER BY issued_at DESC, id DESC LIMIT 240",
                (rs, n) -> map(rs), organizationId);
    }

    @Override
    public List<Invoice> listAll(Invoice.Status status, int limit) {
        return status == null
                ? jdbc.query("SELECT * FROM invoices ORDER BY issued_at DESC, id DESC LIMIT ?", (rs, n) -> map(rs), limit)
                : jdbc.query("SELECT * FROM invoices WHERE status = ? ORDER BY issued_at DESC, id DESC LIMIT ?",
                (rs, n) -> map(rs), status.name(), limit);
    }

    @Override
    public void markPaid(long id, String reference) {
        jdbc.update("UPDATE invoices SET status = 'PAID', paid_at = now(), payment_reference = ? "
                + "WHERE id = ? AND status = 'ISSUED'", reference, id);
    }

    @Override
    public void markVoided(long id, String reason) {
        jdbc.update("UPDATE invoices SET status = 'VOIDED', voided_at = now(), void_reason = ? "
                + "WHERE id = ? AND status <> 'VOIDED'", reason, id);
    }

    @Override
    public List<PendingStatement> statementsWithoutInvoice(int limit) {
        return jdbc.query("""
                SELECT s.organization_id, s.period_month FROM billing_statements s
                WHERE s.total_halalas > 0 AND NOT EXISTS (SELECT 1 FROM invoices i
                      WHERE i.organization_id = s.organization_id AND i.period_month = s.period_month
                        AND i.kind = 'INVOICE')
                ORDER BY s.period_month, s.organization_id LIMIT ?
                """, (rs, n) -> new PendingStatement(rs.getLong(1),
                YearMonth.from(rs.getObject(2, LocalDate.class))), limit);
    }

    @Override
    public Optional<BillingProfile> profile(long organizationId) {
        return jdbc.query("SELECT * FROM billing_profiles WHERE organization_id = ?", (rs, n) -> new BillingProfile(
                rs.getString("legal_name"), rs.getString("vat_number"), rs.getString("cr_number"),
                rs.getString("address_line"), rs.getString("city"), rs.getString("postal_code"),
                rs.getString("country"), rs.getString("billing_email")), organizationId).stream().findFirst();
    }

    @Override
    public void saveProfile(long organizationId, BillingProfile p) {
        jdbc.update("""
                INSERT INTO billing_profiles (organization_id, legal_name, vat_number, cr_number, address_line, city,
                       postal_code, country, billing_email, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (organization_id) DO UPDATE SET legal_name = EXCLUDED.legal_name,
                       vat_number = EXCLUDED.vat_number, cr_number = EXCLUDED.cr_number,
                       address_line = EXCLUDED.address_line, city = EXCLUDED.city, postal_code = EXCLUDED.postal_code,
                       country = EXCLUDED.country, billing_email = EXCLUDED.billing_email, updated_at = now()
                """, organizationId, p.legalName(), p.vatNumber(), p.crNumber(), p.addressLine(), p.city(),
                p.postalCode(), p.country(), p.billingEmail());
    }

    @Override
    public String organizationName(long organizationId) {
        return jdbc.query("SELECT name FROM organizations WHERE id = ?", (rs, n) -> rs.getString(1), organizationId)
                .stream().findFirst().orElse("Organisation " + organizationId);
    }

    @Override
    public List<RevenueMonth> revenue(int year) {
        return jdbc.query("""
                SELECT to_char(period_month, 'YYYY-MM') AS month, currency,
                       coalesce(sum(total_minor) FILTER (WHERE kind = 'INVOICE'), 0) AS invoiced,
                       coalesce(sum(vat_minor) FILTER (WHERE kind = 'INVOICE'), 0)
                         - coalesce(sum(vat_minor) FILTER (WHERE kind = 'CREDIT_NOTE'), 0) AS vat,
                       coalesce(sum(total_minor) FILTER (WHERE kind = 'CREDIT_NOTE'), 0) AS credited,
                       coalesce(sum(total_minor) FILTER (WHERE kind = 'INVOICE' AND paid_at IS NOT NULL), 0) AS paid,
                       coalesce(sum(total_minor) FILTER (WHERE kind = 'INVOICE' AND status = 'ISSUED'), 0) AS outstanding,
                       count(*) FILTER (WHERE kind = 'INVOICE') AS invoices
                FROM invoices
                WHERE period_month >= make_date(?, 1, 1) AND period_month < make_date(? + 1, 1, 1)
                GROUP BY 1, 2 ORDER BY 1, 2
                """, (rs, n) -> new RevenueMonth(rs.getString("month"), rs.getString("currency"),
                rs.getLong("invoiced"), rs.getLong("vat"), rs.getLong("credited"), rs.getLong("paid"),
                rs.getLong("outstanding"), rs.getInt("invoices")), year, year);
    }

    private Invoice map(ResultSet rs) throws SQLException {
        long original = rs.getLong("original_invoice_id");
        Long originalId = rs.wasNull() ? null : original;
        return new Invoice(rs.getLong("id"), rs.getLong("organization_id"), rs.getString("number"),
                Invoice.Kind.valueOf(rs.getString("kind")), Invoice.Type.valueOf(rs.getString("invoice_type")),
                Invoice.Status.valueOf(rs.getString("status")),
                YearMonth.from(rs.getObject("period_month", LocalDate.class)), originalId, rs.getString("currency"),
                rs.getLong("subtotal_minor"), rs.getLong("vat_minor"), rs.getLong("total_minor"),
                json.readValue(rs.getString("lines"), LINES), json.readValue(rs.getString("seller"), Invoice.Party.class),
                json.readValue(rs.getString("buyer"), Invoice.Party.class), instant(rs, "issued_at"),
                rs.getObject("supply_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
                rs.getString("qr_tlv"), instant(rs, "paid_at"), rs.getString("payment_reference"),
                instant(rs, "voided_at"), rs.getString("void_reason"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    // ------------------------------------------------------------------ ZATCA phase 2

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() { };

    private static Timestamp at(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static Instant at(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private ZatcaEgs egs(ResultSet rs) throws SQLException {
        return new ZatcaEgs(ZatcaEnvironment.valueOf(rs.getString("environment")),
                ZatcaEgs.Status.valueOf(rs.getString("status")), rs.getString("egs_serial"),
                rs.getString("private_key_encrypted"), rs.getString("csr"), rs.getString("compliance_request_id"),
                rs.getString("compliance_token_encrypted"), rs.getString("compliance_secret_encrypted"),
                rs.getString("production_token_encrypted"), rs.getString("production_secret_encrypted"),
                rs.getString("certificate"), at(rs, "certificate_expires_at"), rs.getLong("icv"),
                rs.getString("last_invoice_hash"), at(rs, "activated_at"), rs.getString("detail"));
    }

    private ZatcaDocument document(ResultSet rs) throws SQLException {
        String w = rs.getString("warnings");
        String e = rs.getString("errors");
        return new ZatcaDocument(rs.getLong("invoice_id"), rs.getLong("organization_id"), rs.getLong("icv"),
                rs.getObject("uuid", java.util.UUID.class), rs.getString("invoice_hash"), rs.getString("previous_hash"),
                rs.getString("signed_xml"), rs.getString("qr_tlv"), ZatcaDocument.Status.valueOf(rs.getString("status")),
                rs.getString("cleared_xml"), w == null ? List.of() : json.readValue(w, STRINGS),
                e == null ? List.of() : json.readValue(e, STRINGS), rs.getInt("attempts"), at(rs, "next_attempt_at"),
                at(rs, "created_at"), at(rs, "submitted_at"));
    }

    @Override
    public Optional<ZatcaEgs> egs() {
        return jdbc.query("SELECT * FROM zatca_egs WHERE id = 1", (rs, n) -> egs(rs)).stream().findFirst();
    }

    @Override
    public Optional<ZatcaEgs> lockEgs() {
        return jdbc.query("SELECT * FROM zatca_egs WHERE id = 1 FOR UPDATE", (rs, n) -> egs(rs)).stream().findFirst();
    }

    @Override
    public void saveEgs(ZatcaEgs e, Instant now) {
        jdbc.update("""
                INSERT INTO zatca_egs (id, environment, status, egs_serial, private_key_encrypted, csr,
                    compliance_request_id, compliance_token_encrypted, compliance_secret_encrypted,
                    production_token_encrypted, production_secret_encrypted, certificate, certificate_expires_at, icv,
                    last_invoice_hash, activated_at, detail, updated_at)
                VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET environment = EXCLUDED.environment, status = EXCLUDED.status,
                    egs_serial = EXCLUDED.egs_serial, private_key_encrypted = EXCLUDED.private_key_encrypted,
                    csr = EXCLUDED.csr, compliance_request_id = EXCLUDED.compliance_request_id,
                    compliance_token_encrypted = EXCLUDED.compliance_token_encrypted,
                    compliance_secret_encrypted = EXCLUDED.compliance_secret_encrypted,
                    production_token_encrypted = EXCLUDED.production_token_encrypted,
                    production_secret_encrypted = EXCLUDED.production_secret_encrypted,
                    certificate = EXCLUDED.certificate, certificate_expires_at = EXCLUDED.certificate_expires_at,
                    icv = GREATEST(zatca_egs.icv, EXCLUDED.icv), last_invoice_hash = EXCLUDED.last_invoice_hash,
                    activated_at = EXCLUDED.activated_at, detail = EXCLUDED.detail, updated_at = EXCLUDED.updated_at""",
                e.environment().name(), e.status().name(), e.egsSerial(), e.privateKeyEncrypted(), e.csr(),
                e.complianceRequestId(), e.complianceTokenEncrypted(), e.complianceSecretEncrypted(),
                e.productionTokenEncrypted(), e.productionSecretEncrypted(), e.certificate(), at(e.certificateExpiresAt()),
                e.icv(), e.lastInvoiceHash(), at(e.activatedAt()), e.detail(), at(now));
    }

    @Override
    public List<Invoice> unsignedInvoices(Instant since, int limit) {
        return jdbc.query("SELECT i.* FROM invoices i WHERE i.issued_at >= ? AND NOT EXISTS "
                + "(SELECT 1 FROM invoice_zatca z WHERE z.invoice_id = i.id) ORDER BY i.issued_at, i.id LIMIT ?",
                (rs, n) -> map(rs), at(since), limit);
    }

    @Override
    public void insertDocument(ZatcaDocument d) {
        jdbc.update("INSERT INTO invoice_zatca (invoice_id, organization_id, icv, uuid, invoice_hash, previous_hash, "
                        + "signed_xml, qr_tlv, status, attempts, next_attempt_at, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", d.invoiceId(), d.organizationId(), d.icv(),
                d.uuid(), d.invoiceHash(), d.previousHash(), d.signedXml(), d.qrTlv(), d.status().name(), d.attempts(),
                at(d.nextAttemptAt()), at(d.createdAt()));
    }

    @Override
    public List<ZatcaDocument> dueDocuments(Instant now, int limit) {
        return jdbc.query("SELECT * FROM invoice_zatca WHERE status = 'PENDING' AND next_attempt_at <= ? "
                + "ORDER BY icv LIMIT ?", (rs, n) -> document(rs), at(now), limit);
    }

    @Override
    public void updateSubmission(long invoiceId, ZatcaDocument.Status status, String clearedXml, List<String> warnings,
                                 List<String> errors, int attempts, Instant nextAttemptAt, Instant submittedAt) {
        jdbc.update("UPDATE invoice_zatca SET status = ?, cleared_xml = COALESCE(?, cleared_xml), "
                        + "warnings = CAST(? AS jsonb), errors = CAST(? AS jsonb), attempts = ?, next_attempt_at = ?, "
                        + "submitted_at = ? WHERE invoice_id = ?", status.name(), clearedXml,
                json.writeValueAsString(warnings), json.writeValueAsString(errors), attempts, at(nextAttemptAt),
                at(submittedAt), invoiceId);
    }

    @Override
    public Optional<ZatcaDocument> document(long invoiceId) {
        return jdbc.query("SELECT * FROM invoice_zatca WHERE invoice_id = ?", (rs, n) -> document(rs), invoiceId)
                .stream().findFirst();
    }

    @Override
    public java.util.Map<ZatcaDocument.Status, Long> counts() {
        java.util.Map<ZatcaDocument.Status, Long> out = new java.util.EnumMap<>(ZatcaDocument.Status.class);
        jdbc.query("SELECT status, count(*) FROM invoice_zatca GROUP BY status",
                rs -> { out.put(ZatcaDocument.Status.valueOf(rs.getString(1)), rs.getLong(2)); });
        return out;
    }

    @Override
    public List<ZatcaDocument> rejected(int limit) {
        return jdbc.query("SELECT * FROM invoice_zatca WHERE status = 'REJECTED' ORDER BY icv DESC LIMIT ?",
                (rs, n) -> document(rs), limit);
    }
}
