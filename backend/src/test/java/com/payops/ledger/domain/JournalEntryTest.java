package com.payops.ledger.domain;

import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JournalEntryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    private static JournalEntry manual(List<JournalLine> lines) {
        return new JournalEntry(1, EntryKind.MANUAL, null, "Test", NOW, 1L, "a@b.test", null, lines);
    }

    @Test
    void balancedEntryPerCurrencyIsAccepted() {
        JournalEntry entry = manual(List.of(
                JournalLine.debit("1000", "SAR", new BigDecimal("100")),
                JournalLine.credit("4000", "SAR", new BigDecimal("100.0000")),
                JournalLine.debit("1000", "USD", new BigDecimal("5")),
                JournalLine.credit("4000", "usd", new BigDecimal("5"))));
        assertThat(entry.lines()).hasSize(4);
        assertThat(entry.lines().get(3).currency()).isEqualTo("USD");
    }

    @Test
    void unbalancedOrCrossCurrencyEntryIsRefused() {
        assertThatThrownBy(() -> manual(List.of(JournalLine.debit("1000", "SAR", BigDecimal.TEN),
                JournalLine.credit("4000", "SAR", BigDecimal.ONE))))
                .isInstanceOf(DomainException.class).hasMessageContaining("differ by 9");
        assertThatThrownBy(() -> manual(List.of(JournalLine.debit("1000", "SAR", BigDecimal.TEN),
                JournalLine.credit("4000", "USD", BigDecimal.TEN))))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void linesMustBeOneSidedPositiveAndAtMostFourDecimals() {
        assertThatThrownBy(() -> new JournalLine("1000", "SAR", BigDecimal.ONE, BigDecimal.ONE))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> JournalLine.debit("1000", "SAR", new BigDecimal("-1")))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> JournalLine.debit("1000", "SAR", new BigDecimal("0.00001")))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> manual(List.of(JournalLine.debit("1000", "SAR", BigDecimal.ONE))))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void postingRulesBalanceAndReversalSwapsSides() {
        JournalEntry capture = LedgerPostings.capture(1, "PAY-1", "PAY-1", new BigDecimal("50"), "SAR", NOW);
        assertThat(capture.lines()).extracting(JournalLine::accountCode)
                .containsExactly(SystemAccount.PROVIDER_CLEARING.code(), SystemAccount.SALES.code());
        assertThat(LedgerPostings.payout(1, 9, "Acme", BigDecimal.TEN, "SAR", NOW).sourceRef())
                .isEqualTo("payout-item:9");

        PostedEntry posted = new PostedEntry(7, 1, EntryKind.PAYMENT_CAPTURE, "PAY-1", "x", NOW, NOW, "s", null, null,
                capture.lines().stream().map(l -> new PostedEntry.Line(l.accountCode(), "n", l.currency(), l.debit(),
                        l.credit())).toList());
        JournalEntry reversal = LedgerPostings.reversal(posted, "void", NOW, null, "s");
        assertThat(reversal.reversesEntryId()).isEqualTo(7L);
        assertThat(reversal.lines().get(0).credit()).isEqualByComparingTo("50");
        assertThat(reversal.lines().get(1).debit()).isEqualByComparingTo("50");
    }
}
