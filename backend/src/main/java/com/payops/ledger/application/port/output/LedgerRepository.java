package com.payops.ledger.application.port.output;

import com.payops.ledger.application.port.input.LedgerQueryUseCase.EntryFilter;
import com.payops.ledger.application.port.input.LedgerQueryUseCase.PeriodLock;
import com.payops.ledger.domain.AccountType;
import com.payops.ledger.domain.JournalEntry;
import com.payops.ledger.domain.LedgerAccount;
import com.payops.ledger.domain.PostedEntry;
import com.payops.ledger.domain.TrialBalance;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface LedgerRepository {

    /** Creates the {@link com.payops.ledger.domain.SystemAccount}s the organisation does not have yet. */
    void ensureSystemAccounts(long organizationId);

    List<LedgerAccount> accounts(long organizationId);

    Optional<LedgerAccount> account(long organizationId, String code);

    LedgerAccount createAccount(long organizationId, String code, String name, AccountType type);

    /**
     * Inserts the entry and its lines. Returns empty, and inserts nothing, when an entry with the
     * same organisation, kind and source reference already exists.
     */
    Optional<Long> post(JournalEntry entry);

    Optional<PostedEntry> entry(long organizationId, long id);

    PageResult<PostedEntry> entries(long organizationId, EntryFilter filter, PageQuery page);

    /** Capture entries of a payment (source {@code ref} or {@code ref#n}), oldest first. */
    List<PostedEntry> captures(long organizationId, String paymentReference);

    List<TrialBalance.Row> trialBalance(long organizationId, Instant asOf, String currency);

    Optional<PeriodLock> periodLock(long organizationId);

    void savePeriodLock(long organizationId, LocalDate lockedThrough, String email);
}
