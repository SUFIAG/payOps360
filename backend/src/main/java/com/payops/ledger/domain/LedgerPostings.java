package com.payops.ledger.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static com.payops.ledger.domain.SystemAccount.BANK;
import static com.payops.ledger.domain.SystemAccount.CHARGEBACKS;
import static com.payops.ledger.domain.SystemAccount.DISBURSEMENTS;
import static com.payops.ledger.domain.SystemAccount.PROVIDER_CLEARING;
import static com.payops.ledger.domain.SystemAccount.REFUNDS;
import static com.payops.ledger.domain.SystemAccount.SALES;

/**
 * The posting rules for automatic entries. Pure functions, so they are easy to test.
 * <pre>
 * capture     Dr PROVIDER_CLEARING   Cr SALES
 * settlement  Dr BANK                Cr PROVIDER_CLEARING
 * refund      Dr REFUNDS             Cr PROVIDER_CLEARING   (the provider deducts it from settlement)
 * chargeback  Dr CHARGEBACKS         Cr PROVIDER_CLEARING
 * payout      Dr DISBURSEMENTS       Cr BANK
 * </pre>
 */
public final class LedgerPostings {

    public static final String SYSTEM_EMAIL = "system@payops360";

    private LedgerPostings() {
    }

    public static JournalEntry capture(long org, String sourceRef, String paymentReference, BigDecimal amount,
                                       String currency, Instant at) {
        return entry(org, EntryKind.PAYMENT_CAPTURE, sourceRef, "Payment " + paymentReference + " captured", at,
                PROVIDER_CLEARING, SALES, amount, currency);
    }

    public static JournalEntry settlement(long org, String paymentReference, BigDecimal amount, String currency,
                                          Instant at) {
        return entry(org, EntryKind.PAYMENT_SETTLE, paymentReference, "Payment " + paymentReference + " settled", at,
                BANK, PROVIDER_CLEARING, amount, currency);
    }

    public static JournalEntry refund(long org, long refundId, String paymentReference, BigDecimal amount,
                                      String currency, Instant at) {
        return entry(org, EntryKind.REFUND, "refund:" + refundId, "Refund of payment " + paymentReference, at,
                REFUNDS, PROVIDER_CLEARING, amount, currency);
    }

    public static JournalEntry chargeback(long org, String paymentReference, BigDecimal amount, String currency,
                                          Instant at) {
        return entry(org, EntryKind.CHARGEBACK, paymentReference, "Chargeback on payment " + paymentReference, at,
                CHARGEBACKS, PROVIDER_CLEARING, amount, currency);
    }

    public static JournalEntry payout(long org, long itemId, String beneficiary, BigDecimal amount, String currency,
                                      Instant at) {
        return entry(org, EntryKind.PAYOUT, "payout-item:" + itemId, "Payout to " + beneficiary, at,
                DISBURSEMENTS, BANK, amount, currency);
    }

    /** Reverses {@code original}: same lines, sides swapped. */
    public static JournalEntry reversal(PostedEntry original, String reason, Instant at, Long userId, String email) {
        String description = "Reversal of entry " + original.id() + (reason == null || reason.isBlank() ? ""
                : ": " + reason.strip());
        return new JournalEntry(original.organizationId(), EntryKind.REVERSAL, null, description, at, userId, email,
                original.id(), original.lines().stream().map(l -> l.toJournalLine().opposite()).toList());
    }

    private static JournalEntry entry(long org, EntryKind kind, String sourceRef, String description, Instant at,
                                      SystemAccount debit, SystemAccount credit, BigDecimal amount, String currency) {
        return new JournalEntry(org, kind, sourceRef, description, at, null, SYSTEM_EMAIL, null,
                List.of(JournalLine.debit(debit.code(), currency, amount),
                        JournalLine.credit(credit.code(), currency, amount)));
    }
}
