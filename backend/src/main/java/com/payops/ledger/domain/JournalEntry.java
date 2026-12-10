package com.payops.ledger.domain;

import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A journal entry to post. It must balance in every currency it touches: the debits equal the
 * credits. The database checks the same rule again at commit (migration V24).
 *
 * @param sourceRef business key of what caused an automatic entry (payment reference, refund id ...);
 *                  unique per organisation and kind, so the same event is never posted twice
 */
public record JournalEntry(long organizationId, EntryKind kind, String sourceRef, String description,
                           Instant effectiveAt, Long postedBy, String postedByEmail, Long reversesEntryId,
                           List<JournalLine> lines) {

    public static final int MAX_LINES = 50;

    public JournalEntry {
        if (kind == null || effectiveAt == null || postedByEmail == null) {
            throw new IllegalArgumentException("kind, effectiveAt and postedByEmail are required");
        }
        if (description == null || description.isBlank()) {
            throw new DomainException("LEDGER_INVALID_ENTRY", "A description is required");
        }
        description = description.strip();
        if (description.length() > 300) {
            description = description.substring(0, 300);
        }
        if ((kind == EntryKind.REVERSAL) != (reversesEntryId != null)) {
            throw new IllegalArgumentException("Only a REVERSAL entry names the entry it reverses");
        }
        lines = lines == null ? List.of() : List.copyOf(lines);
        if (lines.size() < 2 || lines.size() > MAX_LINES) {
            throw new DomainException("LEDGER_INVALID_ENTRY", "An entry needs between 2 and " + MAX_LINES + " lines");
        }
        Map<String, BigDecimal> net = new TreeMap<>();
        for (JournalLine line : lines) {
            net.merge(line.currency(), line.debit().subtract(line.credit()), BigDecimal::add);
        }
        net.forEach((currency, difference) -> {
            if (difference.signum() != 0) {
                throw new DomainException("LEDGER_UNBALANCED",
                        "Debits and credits differ by " + difference.abs().toPlainString() + " " + currency);
            }
        });
    }

    public JournalEntry at(Instant newEffectiveAt) {
        return new JournalEntry(organizationId, kind, sourceRef, description, newEffectiveAt, postedBy, postedByEmail,
                reversesEntryId, lines);
    }
}
