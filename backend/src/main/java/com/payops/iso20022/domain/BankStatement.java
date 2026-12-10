package com.payops.iso20022.domain;

import com.payops.payment.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * One camt.053 statement: the booked movements of one currency in a period.
 *
 * @param from    first day of the period (inclusive, in {@code zone})
 * @param to      last day of the period (inclusive, in {@code zone})
 * @param entries booked entries, oldest first
 */
public record BankStatement(String currency, LocalDate from, LocalDate to, ZoneId zone, List<Entry> entries) {

    /** Statuses that produce a statement entry. */
    public static final Set<PaymentStatus> BOOKED = EnumSet.of(PaymentStatus.SETTLED, PaymentStatus.REFUNDED,
            PaymentStatus.CHARGEBACK);

    public BankStatement {
        entries = List.copyOf(entries);
    }

    /**
     * @param credit         true for CRDT (settlement), false for DBIT (refund or chargeback reversal)
     * @param endToEndId     merchant reference, or NOTPROVIDED
     * @param transactionId  PayOps360 payment reference
     * @param additionalInfo REFUND or CHARGEBACK for debit entries, else null
     */
    public record Entry(BigDecimal amount, String currency, boolean credit, LocalDate bookingDate, String endToEndId,
                        String transactionId, PaymentStatus status, String additionalInfo) {

        public static Entry of(IsoPayment payment, ZoneId zone) {
            boolean credit = payment.status() == PaymentStatus.SETTLED;
            String info = switch (payment.status()) {
                case REFUNDED -> "REFUND";
                case CHARGEBACK -> "CHARGEBACK";
                default -> null;
            };
            String endToEnd = payment.merchantReference() == null || payment.merchantReference().isBlank()
                    ? "NOTPROVIDED" : payment.merchantReference();
            return new Entry(payment.amount().abs(), payment.currency(), credit,
                    payment.statusChangedAt().atZone(zone).toLocalDate(), endToEnd, payment.reference(),
                    payment.status(), info);
        }
    }

    /** Groups booked payments by currency (sorted by code); payments in other statuses are skipped. */
    public static List<BankStatement> of(List<IsoPayment> payments, LocalDate from, LocalDate to, ZoneId zone) {
        Map<String, List<Entry>> byCurrency = new TreeMap<>();
        for (IsoPayment payment : payments) {
            if (BOOKED.contains(payment.status())) {
                byCurrency.computeIfAbsent(payment.currency(), c -> new ArrayList<>()).add(Entry.of(payment, zone));
            }
        }
        List<BankStatement> statements = new ArrayList<>();
        byCurrency.forEach((currency, entries) -> statements.add(new BankStatement(currency, from, to, zone, entries)));
        return statements;
    }

    public BigDecimal creditSum() {
        return entries.stream().filter(Entry::credit).map(Entry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal debitSum() {
        return entries.stream().filter(e -> !e.credit()).map(Entry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public long creditCount() {
        return entries.stream().filter(Entry::credit).count();
    }

    public long debitCount() {
        return entries.size() - creditCount();
    }

    /** Credits minus debits. */
    public BigDecimal net() {
        return creditSum().subtract(debitSum());
    }
}
