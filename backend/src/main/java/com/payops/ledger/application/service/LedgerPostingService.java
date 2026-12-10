package com.payops.ledger.application.service;

import com.payops.ledger.application.port.input.LedgerPostingUseCase;
import com.payops.ledger.application.port.output.LedgerRepository;
import com.payops.ledger.application.port.output.LedgerSourceFeed;
import com.payops.ledger.application.port.output.LedgerSourceFeed.Cursor;
import com.payops.ledger.application.port.output.LedgerSourceFeed.PaymentRow;
import com.payops.ledger.application.port.output.LedgerSourceFeed.PayoutItemRow;
import com.payops.ledger.application.port.output.LedgerSourceFeed.RefundRow;
import com.payops.ledger.application.port.output.LedgerSourceFeed.Source;
import com.payops.ledger.domain.JournalEntry;
import com.payops.ledger.domain.LedgerPostings;
import com.payops.ledger.domain.PostedEntry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Turns payment, refund and payout changes into journal entries. Runs from a scheduled job over a
 * keyset change feed, so every write path (API, webhooks, imports, seeding) is covered without
 * touching those modules. Each source row is posted in its own transaction together with the cursor
 * move, and every entry has a unique source key, so a re-run never posts twice.
 * <p>
 * A row that fails stops that source for this run without moving the cursor past it; the next run
 * retries it. Entries dated inside a locked period are posted at the current time instead.
 */
@Slf4j
@Service
public class LedgerPostingService implements LedgerPostingUseCase {

    static final int BATCH = 200;
    private static final Set<String> CAPTURED = Set.of("CAPTURED", "PROCESSING", "SETTLED", "REFUNDED", "CHARGEBACK");
    private static final Set<String> SETTLED = Set.of("SETTLED", "REFUNDED", "CHARGEBACK");

    private final LedgerRepository ledger;
    private final LedgerSourceFeed feed;
    private final TransactionTemplate tx;
    private final Clock clock;

    public LedgerPostingService(LedgerRepository ledger, LedgerSourceFeed feed, PlatformTransactionManager txManager,
                                Clock clock) {
        this.ledger = ledger;
        this.feed = feed;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    @Override
    public int postPending(Instant upTo) {
        Run run = new Run();
        int posted = drain(Source.PAYMENTS, c -> feed.payments(c, upTo, BATCH), PaymentRow::updatedAt, PaymentRow::id,
                r -> postPayment(run, r));
        posted += drain(Source.REFUNDS, c -> feed.refunds(c, upTo, BATCH), RefundRow::updatedAt, RefundRow::id,
                r -> postRefund(run, r));
        posted += drain(Source.PAYOUT_ITEMS, c -> feed.payoutItems(c, upTo, BATCH), PayoutItemRow::updatedAt,
                PayoutItemRow::id, r -> postPayoutItem(run, r));
        return posted;
    }

    private <R> int drain(Source source, Function<Cursor, List<R>> next, Function<R, Instant> at,
                          Function<R, Long> id, Function<R, Integer> post) {
        int total = 0;
        Cursor cursor = feed.cursor(source);
        while (true) {
            List<R> rows = next.apply(cursor);
            for (R row : rows) {
                Cursor after = new Cursor(at.apply(row), id.apply(row));
                try {
                    Integer n = tx.execute(status -> {
                        int count = post.apply(row);
                        feed.saveCursor(source, after, count);
                        return count;
                    });
                    total += n == null ? 0 : n;
                    cursor = after;
                } catch (RuntimeException e) {
                    log.error("Ledger: posting {} row {} failed; will retry next run", source, id.apply(row), e);
                    return total;
                }
            }
            if (rows.size() < BATCH) {
                return total;
            }
        }
    }

    // ------------------------------------------------------------------ posting rules per source

    private int postPayment(Run run, PaymentRow p) {
        if (p.amount() == null || p.amount().signum() <= 0) {
            return 0;
        }
        long org = p.organizationId();
        run.prepare(org);
        int posted = 0;
        if (!"INITIATED".equals(p.status())) {
            posted += syncCapture(run, p);
        }
        if (SETTLED.contains(p.status())) {
            posted += post(run, LedgerPostings.settlement(org, p.reference(), p.amount(), p.currency(),
                    first(p.settledAt(), p.statusChangedAt(), p.updatedAt())));
        }
        if ("CHARGEBACK".equals(p.status())) {
            posted += post(run, LedgerPostings.chargeback(org, p.reference(), p.amount(), p.currency(),
                    first(p.statusChangedAt(), p.updatedAt())));
        }
        return posted;
    }

    /**
     * Keeps exactly one live capture while the payment is captured or later, and none while it is
     * not (for example after CAPTURED to FAILED). A capture undone this way is reversed; a payment
     * captured again after a retry gets a new capture {@code ref#n}.
     */
    private int syncCapture(Run run, PaymentRow p) {
        List<PostedEntry> captures = ledger.captures(p.organizationId(), p.reference());
        List<PostedEntry> live = captures.stream().filter(e -> e.reversedByEntryId() == null).toList();
        boolean wanted = CAPTURED.contains(p.status());
        if (wanted && live.isEmpty()) {
            String ref = captures.isEmpty() ? p.reference() : p.reference() + "#" + (captures.size() + 1);
            return post(run, LedgerPostings.capture(p.organizationId(), ref, p.reference(), p.amount(), p.currency(),
                    first(p.capturedAt(), p.statusChangedAt(), p.updatedAt())));
        }
        if (!wanted && !live.isEmpty()) {
            int n = 0;
            for (PostedEntry capture : live) {
                n += post(run, LedgerPostings.reversal(capture, "payment " + p.reference() + " is " + p.status(),
                        first(p.statusChangedAt(), p.updatedAt()), null, LedgerPostings.SYSTEM_EMAIL));
            }
            return n;
        }
        return 0;
    }

    private int postRefund(Run run, RefundRow r) {
        if (!"SUCCEEDED".equals(r.status())) {
            return 0;
        }
        run.prepare(r.organizationId());
        return post(run, LedgerPostings.refund(r.organizationId(), r.id(), r.paymentReference(), r.amount(),
                r.currency(), r.updatedAt()));
    }

    private int postPayoutItem(Run run, PayoutItemRow i) {
        if (!"SUCCEEDED".equals(i.status())) {
            return 0;
        }
        run.prepare(i.organizationId());
        return post(run, LedgerPostings.payout(i.organizationId(), i.id(), i.beneficiaryName(), i.amount(),
                i.currency(), first(i.completedAt(), i.updatedAt())));
    }

    private int post(Run run, JournalEntry entry) {
        LocalDate lock = run.locks.get(entry.organizationId());
        JournalEntry dated = entry;
        if (lock != null && !LocalDate.ofInstant(entry.effectiveAt(), ZoneOffset.UTC).isAfter(lock)) {
            dated = entry.at(clock.instant());
        }
        return ledger.post(dated).isPresent() ? 1 : 0;
    }

    private static Instant first(Instant... candidates) {
        for (Instant c : candidates) {
            if (c != null) {
                return c;
            }
        }
        throw new IllegalStateException("No timestamp");
    }

    /** Per-run cache: system accounts created and period locks read once per organisation. */
    private final class Run {
        private final Set<Long> prepared = new HashSet<>();
        private final Map<Long, LocalDate> locks = new HashMap<>();

        void prepare(long org) {
            if (prepared.add(org)) {
                ledger.ensureSystemAccounts(org);
                ledger.periodLock(org).ifPresent(l -> locks.put(org, l.lockedThrough()));
            }
        }
    }
}
