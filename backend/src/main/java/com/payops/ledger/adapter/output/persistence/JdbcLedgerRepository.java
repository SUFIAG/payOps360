package com.payops.ledger.adapter.output.persistence;

import com.payops.ledger.application.port.input.LedgerQueryUseCase.EntryFilter;
import com.payops.ledger.application.port.input.LedgerQueryUseCase.PeriodLock;
import com.payops.ledger.application.port.output.LedgerRepository;
import com.payops.ledger.domain.AccountType;
import com.payops.ledger.domain.EntryKind;
import com.payops.ledger.domain.JournalEntry;
import com.payops.ledger.domain.JournalLine;
import com.payops.ledger.domain.LedgerAccount;
import com.payops.ledger.domain.PostedEntry;
import com.payops.ledger.domain.SystemAccount;
import com.payops.ledger.domain.TrialBalance;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
class JdbcLedgerRepository implements LedgerRepository {

    private static final String ENTRY_COLUMNS = """
            e.id, e.organization_id, e.kind, e.source_ref, e.description, e.effective_at, e.posted_at,
            e.posted_by_email, e.reverses_entry_id,
            (SELECT r.id FROM ledger_entries r WHERE r.reverses_entry_id = e.id) AS reversed_by_entry_id
            """;

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ accounts

    @Override
    public void ensureSystemAccounts(long organizationId) {
        for (SystemAccount a : SystemAccount.values()) {
            jdbc.update("""
                    INSERT INTO ledger_accounts (organization_id, code, name, type, system)
                    VALUES (?, ?, ?, ?, TRUE) ON CONFLICT (organization_id, code) DO NOTHING
                    """, organizationId, a.code(), a.accountName(), a.type().name());
        }
    }

    @Override
    public List<LedgerAccount> accounts(long organizationId) {
        return jdbc.query("SELECT * FROM ledger_accounts WHERE organization_id = ? ORDER BY code",
                (rs, n) -> account(rs), organizationId);
    }

    @Override
    public Optional<LedgerAccount> account(long organizationId, String code) {
        return jdbc.query("SELECT * FROM ledger_accounts WHERE organization_id = ? AND code = ?",
                (rs, n) -> account(rs), organizationId, code).stream().findFirst();
    }

    @Override
    public LedgerAccount createAccount(long organizationId, String code, String name, AccountType type) {
        jdbc.update("INSERT INTO ledger_accounts (organization_id, code, name, type) VALUES (?, ?, ?, ?)",
                organizationId, code, name, type.name());
        return account(organizationId, code).orElseThrow();
    }

    // ------------------------------------------------------------------ posting

    @Override
    public Optional<Long> post(JournalEntry entry) {
        long org = entry.organizationId();
        Map<String, Long> accountIds = new HashMap<>();
        for (JournalLine line : entry.lines()) {
            Long id = accountIds.computeIfAbsent(line.accountCode(), code -> jdbc.query(
                    "SELECT id FROM ledger_accounts WHERE organization_id = ? AND code = ?",
                    (rs, n) -> rs.getLong(1), org, code).stream().findFirst().orElse(null));
            if (id == null) {
                throw new DomainException("LEDGER_UNKNOWN_ACCOUNT", "Unknown account " + line.accountCode());
            }
        }
        List<Long> ids = jdbc.query("""
                INSERT INTO ledger_entries (organization_id, kind, source_ref, description, effective_at, posted_by,
                                            posted_by_email, reverses_entry_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (organization_id, kind, source_ref) WHERE source_ref IS NOT NULL DO NOTHING
                RETURNING id
                """, (rs, n) -> rs.getLong(1), org, entry.kind().name(), entry.sourceRef(), entry.description(),
                Timestamp.from(entry.effectiveAt()), entry.postedBy(), entry.postedByEmail(), entry.reversesEntryId());
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        long entryId = ids.get(0);
        for (JournalLine line : entry.lines()) {
            jdbc.update("""
                    INSERT INTO ledger_lines (organization_id, entry_id, account_id, currency, debit, credit)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, org, entryId, accountIds.get(line.accountCode()), line.currency(), line.debit(),
                    line.credit());
        }
        return Optional.of(entryId);
    }

    // ------------------------------------------------------------------ entries

    @Override
    public Optional<PostedEntry> entry(long organizationId, long id) {
        List<PostedEntry> found = load("SELECT " + ENTRY_COLUMNS + " FROM ledger_entries e "
                + "WHERE e.organization_id = ? AND e.id = ?", List.of(organizationId, id));
        return found.stream().findFirst();
    }

    @Override
    public PageResult<PostedEntry> entries(long organizationId, EntryFilter f, PageQuery page) {
        StringBuilder where = new StringBuilder(" WHERE e.organization_id = ?");
        List<Object> args = new ArrayList<>(List.of(organizationId));
        if (f.kind() != null) {
            where.append(" AND e.kind = ?");
            args.add(f.kind().name());
        }
        if (f.sourceRef() != null && !f.sourceRef().isBlank()) {
            where.append(" AND (e.source_ref = ? OR e.source_ref LIKE ? ESCAPE '\\')");
            args.add(f.sourceRef().trim());
            args.add(likeEscape(f.sourceRef().trim()) + "#%");
        }
        if (f.from() != null) {
            where.append(" AND e.effective_at >= ?");
            args.add(Timestamp.from(f.from()));
        }
        if (f.to() != null) {
            where.append(" AND e.effective_at < ?");
            args.add(Timestamp.from(f.to()));
        }
        if ((f.accountCode() != null && !f.accountCode().isBlank()) || (f.currency() != null && !f.currency().isBlank())) {
            where.append(" AND EXISTS (SELECT 1 FROM ledger_lines l JOIN ledger_accounts a ON a.id = l.account_id "
                    + "WHERE l.entry_id = e.id");
            if (f.accountCode() != null && !f.accountCode().isBlank()) {
                where.append(" AND a.code = ?");
                args.add(f.accountCode().trim().toUpperCase());
            }
            if (f.currency() != null && !f.currency().isBlank()) {
                where.append(" AND l.currency = ?");
                args.add(f.currency().trim().toUpperCase());
            }
            where.append(")");
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM ledger_entries e" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(page.size());
        pageArgs.add((long) page.page() * page.size());
        List<PostedEntry> items = load("SELECT " + ENTRY_COLUMNS + " FROM ledger_entries e" + where
                + " ORDER BY e.effective_at DESC, e.id DESC LIMIT ? OFFSET ?", pageArgs);
        return new PageResult<>(items, page.page(), page.size(), total == null ? 0 : total);
    }

    @Override
    public List<PostedEntry> captures(long organizationId, String paymentReference) {
        return load("SELECT " + ENTRY_COLUMNS + " FROM ledger_entries e WHERE e.organization_id = ? "
                        + "AND e.kind = 'PAYMENT_CAPTURE' AND (e.source_ref = ? OR e.source_ref LIKE ? ESCAPE '\\') "
                        + "ORDER BY e.id",
                List.of(organizationId, paymentReference, likeEscape(paymentReference) + "#%"));
    }

    @Override
    public List<TrialBalance.Row> trialBalance(long organizationId, Instant asOf, String currency) {
        List<Object> args = new ArrayList<>(List.of(organizationId, Timestamp.from(asOf)));
        String ccy = "";
        if (currency != null) {
            ccy = " AND l.currency = ?";
            args.add(currency);
        }
        return jdbc.query("""
                SELECT a.code, a.name, a.type, l.currency, sum(l.debit) AS debit, sum(l.credit) AS credit
                FROM ledger_lines l
                JOIN ledger_entries e ON e.id = l.entry_id
                JOIN ledger_accounts a ON a.id = l.account_id
                WHERE l.organization_id = ? AND e.effective_at <= ?""" + ccy + """
                 GROUP BY a.code, a.name, a.type, l.currency
                 ORDER BY a.code, l.currency
                """, (rs, n) -> {
            AccountType type = AccountType.valueOf(rs.getString("type"));
            BigDecimal debit = rs.getBigDecimal("debit");
            BigDecimal credit = rs.getBigDecimal("credit");
            BigDecimal balance = type.debitNormal() ? debit.subtract(credit) : credit.subtract(debit);
            return new TrialBalance.Row(rs.getString("code"), rs.getString("name"), type, rs.getString("currency"),
                    debit, credit, balance);
        }, args.toArray());
    }

    // ------------------------------------------------------------------ period lock

    @Override
    public Optional<PeriodLock> periodLock(long organizationId) {
        return jdbc.query("SELECT * FROM ledger_period_locks WHERE organization_id = ?",
                (rs, n) -> new PeriodLock(rs.getObject("locked_through", LocalDate.class),
                        rs.getString("locked_by_email"), rs.getTimestamp("updated_at").toInstant()),
                organizationId).stream().findFirst();
    }

    @Override
    public void savePeriodLock(long organizationId, LocalDate lockedThrough, String email) {
        jdbc.update("""
                INSERT INTO ledger_period_locks (organization_id, locked_through, locked_by_email, updated_at)
                VALUES (?, ?, ?, now())
                ON CONFLICT (organization_id) DO UPDATE SET locked_through = EXCLUDED.locked_through,
                       locked_by_email = EXCLUDED.locked_by_email, updated_at = now()
                """, organizationId, lockedThrough, email);
    }

    // ------------------------------------------------------------------ mapping

    private List<PostedEntry> load(String sql, List<Object> args) {
        record Head(long id, long org, EntryKind kind, String sourceRef, String description, Instant effectiveAt,
                    Instant postedAt, String email, Long reverses, Long reversedBy) {
        }
        List<Head> heads = jdbc.query(sql, (rs, n) -> new Head(rs.getLong("id"), rs.getLong("organization_id"),
                EntryKind.valueOf(rs.getString("kind")), rs.getString("source_ref"), rs.getString("description"),
                rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("posted_at").toInstant(),
                rs.getString("posted_by_email"), nullableLong(rs, "reverses_entry_id"),
                nullableLong(rs, "reversed_by_entry_id")), args.toArray());
        if (heads.isEmpty()) {
            return List.of();
        }
        String ids = heads.stream().map(h -> String.valueOf(h.id())).collect(Collectors.joining(","));
        Map<Long, List<PostedEntry.Line>> lines = new LinkedHashMap<>();
        jdbc.query("""
                SELECT l.entry_id, a.code, a.name, l.currency, l.debit, l.credit
                FROM ledger_lines l JOIN ledger_accounts a ON a.id = l.account_id
                WHERE l.entry_id IN (%s) ORDER BY l.entry_id, l.id
                """.formatted(ids), rs -> {
            lines.computeIfAbsent(rs.getLong("entry_id"), k -> new ArrayList<>()).add(new PostedEntry.Line(
                    rs.getString("code"), rs.getString("name"), rs.getString("currency"),
                    rs.getBigDecimal("debit"), rs.getBigDecimal("credit")));
        });
        return heads.stream().map(h -> new PostedEntry(h.id(), h.org(), h.kind(), h.sourceRef(), h.description(),
                h.effectiveAt(), h.postedAt(), h.email(), h.reverses(), h.reversedBy(),
                lines.getOrDefault(h.id(), Collections.emptyList()))).toList();
    }

    private static LedgerAccount account(ResultSet rs) throws SQLException {
        return new LedgerAccount(rs.getLong("id"), rs.getLong("organization_id"), rs.getString("code"),
                rs.getString("name"), AccountType.valueOf(rs.getString("type")), rs.getBoolean("system"),
                rs.getBoolean("active"), rs.getTimestamp("created_at").toInstant());
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    private static String likeEscape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
