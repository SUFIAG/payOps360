package com.payops.ledger.application.port.input;

import com.payops.ledger.application.port.input.LedgerQueryUseCase.PeriodLock;
import com.payops.ledger.domain.AccountType;
import com.payops.ledger.domain.JournalLine;
import com.payops.ledger.domain.LedgerAccount;
import com.payops.ledger.domain.PostedEntry;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public interface LedgerCommandUseCase {

    LedgerAccount createAccount(Actor actor, String code, String name, AccountType type, RequestContext context);

    /** A manual (adjusting) journal entry. It must balance and may not be dated inside a locked period. */
    PostedEntry postManual(Actor actor, String description, Instant effectiveAt, List<JournalLine> lines,
                           RequestContext context);

    /** Posts the opposite of entry {@code id}, dated now. An entry can be reversed once. */
    PostedEntry reverse(Actor actor, long id, String reason, RequestContext context);

    /** Closes every day up to and including {@code lockedThrough}. A lock can only move forward. */
    PeriodLock lockPeriod(Actor actor, LocalDate lockedThrough, RequestContext context);
}
