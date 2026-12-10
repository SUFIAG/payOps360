package com.payops.ledger.application.port.input;

import com.payops.ledger.domain.EntryKind;
import com.payops.ledger.domain.LedgerAccount;
import com.payops.ledger.domain.PostedEntry;
import com.payops.ledger.domain.TrialBalance;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface LedgerQueryUseCase {

    List<LedgerAccount> accounts(long organizationId);

    TrialBalance trialBalance(long organizationId, Instant asOf, String currency);

    PageResult<PostedEntry> entries(long organizationId, EntryFilter filter, PageQuery page);

    PostedEntry entry(long organizationId, long id);

    Optional<PeriodLock> periodLock(long organizationId);

    /** All filters optional. {@code sourceRef} also matches a payment's later captures ({@code ref#2}). */
    record EntryFilter(EntryKind kind, String accountCode, String currency, String sourceRef, Instant from,
                       Instant to) {
    }

    record PeriodLock(LocalDate lockedThrough, String lockedByEmail, Instant updatedAt) {
    }
}
