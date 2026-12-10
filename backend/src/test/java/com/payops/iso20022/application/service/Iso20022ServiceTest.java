package com.payops.iso20022.application.service;

import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.iso20022.application.port.input.Iso20022UseCase;
import com.payops.iso20022.application.port.output.IsoPaymentSource;
import com.payops.iso20022.domain.IsoPayment;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Iso20022ServiceTest {

    private static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");
    private static final Actor ACTOR = new Actor(5, 42, "analyst@example.com", "ANALYST");
    private static final RequestContext CTX = new RequestContext("10.0.0.2", "junit");

    private final List<AuditEntry> audits = new ArrayList<>();
    private final FakePayments payments = new FakePayments();
    private final Iso20022Service service = new Iso20022Service(payments, org -> RIYADH, audits::add,
            Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void queriesTheWholeDaysInTheOrganisationsZoneAndAudits() {
        payments.rows = List.of(new IsoPayment("PAY-1", "O-1", BigDecimal.TEN, "SAR", PaymentStatus.SETTLED, null,
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-02T00:00:00Z")));

        Iso20022UseCase.StatementReport report = service.bankStatements(ACTOR, LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 7), "sar", CTX);

        assertThat(payments.from).isEqualTo(Instant.parse("2026-11-30T21:00:00Z"));
        assertThat(payments.to).isEqualTo(Instant.parse("2026-12-07T21:00:00Z"));
        assertThat(payments.currency).isEqualTo("SAR");
        assertThat(payments.statuses).containsExactlyInAnyOrder(PaymentStatus.SETTLED, PaymentStatus.REFUNDED,
                PaymentStatus.CHARGEBACK);
        assertThat(report.statements()).singleElement().satisfies(s -> assertThat(s.entries()).hasSize(1));
        assertThat(audits).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo(AuditAction.ISO20022_EXPORTED);
            assertThat(a.organizationId()).isEqualTo(42L);
            assertThat(a.details()).containsEntry("entries", "1").containsEntry("currency", "SAR");
        });
    }

    @Test
    void requestedCurrencyWithoutMovementsGivesAnEmptyStatement() {
        Iso20022UseCase.StatementReport report = service.bankStatements(ACTOR, LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 1), "AED", CTX);
        assertThat(report.statements()).singleElement().satisfies(s -> {
            assertThat(s.currency()).isEqualTo("AED");
            assertThat(s.entries()).isEmpty();
        });
    }

    @Test
    void rangesLongerThan31DaysOrReversedAreRejected() {
        assertThatThrownBy(() -> service.bankStatements(ACTOR, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1),
                null, CTX)).isInstanceOf(DomainException.class).hasMessageContaining("31");
        assertThatThrownBy(() -> service.bankStatements(ACTOR, LocalDate.of(2026, 2, 2), LocalDate.of(2026, 2, 1),
                null, CTX)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.bankStatements(ACTOR, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 1),
                "S1R", CTX)).isInstanceOf(DomainException.class);
        // Exactly 31 days is allowed.
        service.bankStatements(ACTOR, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), null, CTX);
        assertThat(audits).hasSize(1);
    }

    @Test
    void moreThan50000EntriesIsRejected() {
        payments.fakeCount = Iso20022UseCase.MAX_STATEMENT_ENTRIES + 1;
        assertThatThrownBy(() -> service.bankStatements(ACTOR, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2),
                null, CTX)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).code()).isEqualTo("ISO_STATEMENT_TOO_LARGE");
        assertThat(payments.maxRows).isEqualTo(Iso20022UseCase.MAX_STATEMENT_ENTRIES + 1);
        assertThat(audits).isEmpty();
    }

    @Test
    void unknownPaymentIsNotFound() {
        assertThatThrownBy(() -> service.paymentStatus(42, "PAY-NONE")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void statusReportMapsTheStatus() {
        payments.single = new IsoPayment("PAY-9", null, BigDecimal.ONE, "SAR", PaymentStatus.CAPTURED, null,
                Instant.EPOCH, Instant.EPOCH);
        Iso20022UseCase.StatusReport report = service.paymentStatus(42, "PAY-9");
        assertThat(report.status().code()).isEqualTo("ACSP");
        assertThat(report.zone()).isEqualTo(RIYADH);
    }

    private static final class FakePayments implements IsoPaymentSource {
        List<IsoPayment> rows = List.of();
        IsoPayment single;
        Integer fakeCount;
        Set<PaymentStatus> statuses;
        String currency;
        Instant from;
        Instant to;
        int maxRows;

        @Override
        public Optional<IsoPayment> byReference(long organizationId, String reference) {
            return Optional.ofNullable(single);
        }

        @Override
        public int forEachByStatusChange(long organizationId, Set<PaymentStatus> statuses, String currency,
                                         Instant from, Instant to, int maxRows, Consumer<IsoPayment> sink) {
            this.statuses = statuses;
            this.currency = currency;
            this.from = from;
            this.to = to;
            this.maxRows = maxRows;
            rows.forEach(sink);
            return fakeCount != null ? fakeCount : rows.size();
        }
    }
}
