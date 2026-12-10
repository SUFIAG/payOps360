package com.payops.ledger.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.ledger.application.port.input.LedgerCommandUseCase;
import com.payops.ledger.application.port.input.LedgerQueryUseCase;
import com.payops.ledger.application.port.output.LedgerRepository;
import com.payops.ledger.domain.AccountType;
import com.payops.ledger.domain.EntryKind;
import com.payops.ledger.domain.JournalEntry;
import com.payops.ledger.domain.JournalLine;
import com.payops.ledger.domain.LedgerAccount;
import com.payops.ledger.domain.LedgerPostings;
import com.payops.ledger.domain.PostedEntry;
import com.payops.ledger.domain.TrialBalance;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Transactional
public class LedgerService implements LedgerQueryUseCase, LedgerCommandUseCase {

    private static final Pattern ACCOUNT_CODE = Pattern.compile("[0-9A-Z][0-9A-Z_.-]{0,19}");
    /** Manual entries may be back-dated at most this far, and never into the future beyond one day. */
    private static final int MAX_BACKDATE_DAYS = 400;

    private final LedgerRepository ledger;
    private final AuditTrail auditTrail;
    private final Clock clock;

    // ------------------------------------------------------------------ queries

    @Override
    @Transactional(readOnly = true)
    public List<LedgerAccount> accounts(long organizationId) {
        return ledger.accounts(organizationId);
    }

    @Override
    @Transactional(readOnly = true)
    public TrialBalance trialBalance(long organizationId, Instant asOf, String currency) {
        Instant at = asOf == null ? clock.instant() : asOf;
        String ccy = currency == null || currency.isBlank() ? null : currency.trim().toUpperCase(Locale.ROOT);
        List<TrialBalance.Row> rows = ledger.trialBalance(organizationId, at, ccy);
        Map<String, BigDecimal[]> sums = new TreeMap<>();
        for (TrialBalance.Row row : rows) {
            BigDecimal[] s = sums.computeIfAbsent(row.currency(), c -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            s[0] = s[0].add(row.debit());
            s[1] = s[1].add(row.credit());
        }
        Map<String, TrialBalance.Totals> totals = new LinkedHashMap<>();
        boolean balanced = true;
        for (Map.Entry<String, BigDecimal[]> e : sums.entrySet()) {
            totals.put(e.getKey(), new TrialBalance.Totals(e.getValue()[0], e.getValue()[1]));
            balanced &= e.getValue()[0].compareTo(e.getValue()[1]) == 0;
        }
        return new TrialBalance(at, rows, totals, balanced);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<PostedEntry> entries(long organizationId, EntryFilter filter, PageQuery page) {
        return ledger.entries(organizationId, filter == null ? new EntryFilter(null, null, null, null, null, null)
                : filter, page);
    }

    @Override
    @Transactional(readOnly = true)
    public PostedEntry entry(long organizationId, long id) {
        return ledger.entry(organizationId, id).orElseThrow(() -> new NotFoundException("Ledger entry", id));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PeriodLock> periodLock(long organizationId) {
        return ledger.periodLock(organizationId);
    }

    // ------------------------------------------------------------------ commands

    @Override
    public LedgerAccount createAccount(Actor actor, String code, String name, AccountType type,
                                       RequestContext context) {
        long org = actor.organizationId();
        String normalized = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        if (!ACCOUNT_CODE.matcher(normalized).matches()) {
            throw new DomainException("LEDGER_INVALID_ACCOUNT",
                    "Account codes are 1 to 20 letters, digits, '.', '_' or '-'");
        }
        if (name == null || name.isBlank() || name.strip().length() > 120 || type == null) {
            throw new DomainException("LEDGER_INVALID_ACCOUNT", "An account needs a name (max 120) and a type");
        }
        ledger.ensureSystemAccounts(org);
        if (ledger.account(org, normalized).isPresent()) {
            throw new ConflictException("LEDGER_ACCOUNT_EXISTS", "Account " + normalized + " already exists");
        }
        LedgerAccount account = ledger.createAccount(org, normalized, name.strip(), type);
        audit(actor, AuditAction.LEDGER_ACCOUNT_CREATED, "LEDGER_ACCOUNT", normalized, context,
                Map.of("name", account.name(), "type", type.name()));
        return account;
    }

    @Override
    public PostedEntry postManual(Actor actor, String description, Instant effectiveAt, List<JournalLine> lines,
                                  RequestContext context) {
        long org = actor.organizationId();
        Instant now = clock.instant();
        Instant at = effectiveAt == null ? now : effectiveAt;
        if (at.isAfter(now.plusSeconds(86_400)) || at.isBefore(now.minusSeconds(86_400L * MAX_BACKDATE_DAYS))) {
            throw new DomainException("LEDGER_INVALID_DATE",
                    "The entry date must be within " + MAX_BACKDATE_DAYS + " days back and at most one day ahead");
        }
        requireOpen(org, at);
        ledger.ensureSystemAccounts(org);
        for (JournalLine line : lines == null ? List.<JournalLine>of() : lines) {
            LedgerAccount account = ledger.account(org, line.accountCode().trim().toUpperCase(Locale.ROOT))
                    .orElseThrow(() -> new DomainException("LEDGER_UNKNOWN_ACCOUNT",
                            "Unknown account " + line.accountCode()));
            if (!account.active()) {
                throw new DomainException("LEDGER_INACTIVE_ACCOUNT", "Account " + account.code() + " is inactive");
            }
        }
        List<JournalLine> normalized = lines == null ? List.of() : lines.stream()
                .map(l -> new JournalLine(l.accountCode().trim().toUpperCase(Locale.ROOT), l.currency(), l.debit(),
                        l.credit())).toList();
        JournalEntry entry = new JournalEntry(org, EntryKind.MANUAL, null, description, at, actor.userId(),
                actor.email(), null, normalized);
        long id = ledger.post(entry).orElseThrow();
        audit(actor, AuditAction.LEDGER_ENTRY_POSTED, "LEDGER_ENTRY", String.valueOf(id), context,
                Map.of("kind", EntryKind.MANUAL.name(), "lines", String.valueOf(normalized.size())));
        return entry(org, id);
    }

    @Override
    public PostedEntry reverse(Actor actor, long id, String reason, RequestContext context) {
        long org = actor.organizationId();
        PostedEntry original = entry(org, id);
        if (original.kind() == EntryKind.REVERSAL) {
            throw new ConflictException("LEDGER_REVERSAL_OF_REVERSAL",
                    "A reversal cannot be reversed; post a new entry instead");
        }
        if (original.reversedByEntryId() != null) {
            throw new ConflictException("LEDGER_ALREADY_REVERSED",
                    "Entry " + id + " was already reversed by entry " + original.reversedByEntryId());
        }
        if (reason == null || reason.isBlank()) {
            throw new DomainException("LEDGER_REASON_REQUIRED", "A reason is required to reverse an entry");
        }
        Instant now = clock.instant();
        requireOpen(org, now);
        JournalEntry reversal = LedgerPostings.reversal(original, reason, now, actor.userId(), actor.email());
        long reversalId = ledger.post(reversal).orElseThrow();
        audit(actor, AuditAction.LEDGER_ENTRY_REVERSED, "LEDGER_ENTRY", String.valueOf(id), context,
                Map.of("reversalEntryId", String.valueOf(reversalId), "reason", reason.strip()));
        return entry(org, reversalId);
    }

    @Override
    public PeriodLock lockPeriod(Actor actor, LocalDate lockedThrough, RequestContext context) {
        long org = actor.organizationId();
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (lockedThrough == null || !lockedThrough.isBefore(today)) {
            throw new DomainException("LEDGER_INVALID_LOCK", "Only days before today (UTC) can be locked");
        }
        Optional<PeriodLock> current = ledger.periodLock(org);
        if (current.isPresent() && !lockedThrough.isAfter(current.get().lockedThrough())) {
            throw new ConflictException("LEDGER_LOCK_BACKWARDS",
                    "The ledger is already locked through " + current.get().lockedThrough() + "; a lock only moves forward");
        }
        ledger.savePeriodLock(org, lockedThrough, actor.email());
        audit(actor, AuditAction.LEDGER_PERIOD_LOCKED, "LEDGER_PERIOD", lockedThrough.toString(), context,
                Map.of("previous", current.map(l -> l.lockedThrough().toString()).orElse("none")));
        return ledger.periodLock(org).orElseThrow();
    }

    private void requireOpen(long org, Instant at) {
        ledger.periodLock(org).ifPresent(lock -> {
            if (!LocalDate.ofInstant(at, ZoneOffset.UTC).isAfter(lock.lockedThrough())) {
                throw new ConflictException("LEDGER_PERIOD_LOCKED",
                        "The ledger is locked through " + lock.lockedThrough() + "; date the entry after it");
            }
        });
    }

    private void audit(Actor actor, AuditAction action, String type, String id, RequestContext context,
                       Map<String, String> details) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(), action, type, id,
                AuditOutcome.SUCCESS, context == null ? null : context.ipAddress(),
                context == null ? null : context.userAgent(), new LinkedHashMap<>(details), clock.instant()));
    }
}
