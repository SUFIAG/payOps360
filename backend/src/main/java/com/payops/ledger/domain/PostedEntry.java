package com.payops.ledger.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** A journal entry as stored. {@code reversedByEntryId} is set when a later entry reverses it. */
public record PostedEntry(long id, long organizationId, EntryKind kind, String sourceRef, String description,
                          Instant effectiveAt, Instant postedAt, String postedByEmail, Long reversesEntryId,
                          Long reversedByEntryId, List<Line> lines) {

    public record Line(String accountCode, String accountName, String currency, BigDecimal debit, BigDecimal credit) {

        public JournalLine toJournalLine() {
            return new JournalLine(accountCode, currency, debit, credit);
        }
    }
}
