package com.payops.refund.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.payment.domain.PaymentStatus;
import com.payops.refund.application.port.input.RefundUseCase.RequestCommand;
import com.payops.refund.application.port.output.PaymentAccess;
import com.payops.refund.application.port.output.RefundGateway;
import com.payops.refund.application.port.output.RefundRepository;
import com.payops.refund.domain.FourEyesRequiredException;
import com.payops.refund.domain.Refund;
import com.payops.refund.domain.RefundStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class RefundServiceTest {

    private static final long ORG = 7L;
    private static final Actor MAKER = new Actor(11L, ORG, "maker@payops.test", "OPERATOR");
    private static final Actor CHECKER = new Actor(12L, ORG, "checker@payops.test", "ADMIN");
    private static final RequestContext CTX = new RequestContext("10.0.0.1", "test");
    private static final String REF = "PAY-TEST00000001";

    private final InMemoryRefunds refunds = new InMemoryRefunds();
    private final FakePayments payments = new FakePayments();
    private final FakeGateway gateway = new FakeGateway();
    private RefundService service;

    @BeforeEach
    void setUp() {
        payments.put(PaymentStatus.SETTLED, "150.75", "SAR");
        service = new RefundService(refunds, payments, gateway, mock(AuditTrail.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void theRequesterCannotApproveTheirOwnRefund() {
        Refund requested = service.request(MAKER, REF, new RequestCommand(new BigDecimal("50"), null, "damaged"), CTX);
        assertThat(requested.status()).isEqualTo(RefundStatus.REQUESTED);
        assertThat(requested.amount()).isEqualByComparingTo("50.00");

        assertThatThrownBy(() -> service.approve(MAKER, requested.id(), CTX))
                .isInstanceOf(FourEyesRequiredException.class)
                .extracting(e -> ((DomainException) e).code()).isEqualTo("FOUR_EYES_REQUIRED");
        assertThat(refunds.findById(ORG, requested.id()).orElseThrow().status()).isEqualTo(RefundStatus.REQUESTED);
    }

    @Test
    void refundsCannotExceedThePaymentAmount() {
        service.request(MAKER, REF, new RequestCommand(new BigDecimal("100"), "SAR", null), CTX);
        assertThatThrownBy(() -> service.request(MAKER, REF, new RequestCommand(new BigDecimal("50.76"), null, null), CTX))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).code()).isEqualTo("REFUND_EXCEEDS_PAYMENT");
        // The remainder exactly is fine.
        assertThat(service.request(MAKER, REF, new RequestCommand(new BigDecimal("50.75"), null, null), CTX).status())
                .isEqualTo(RefundStatus.REQUESTED);
    }

    @Test
    void rejectedRefundsFreeTheirAmount() {
        Refund first = service.request(MAKER, REF, new RequestCommand(new BigDecimal("150.75"), null, null), CTX);
        service.reject(CHECKER, first.id(), "duplicate", CTX);
        assertThat(service.request(MAKER, REF, new RequestCommand(new BigDecimal("150.75"), null, null), CTX).status())
                .isEqualTo(RefundStatus.REQUESTED);
    }

    @Test
    void onlySettledPaymentsInThePaymentCurrencyCanBeRefunded() {
        assertThatThrownBy(() -> service.request(MAKER, REF, new RequestCommand(BigDecimal.ONE, "USD", null), CTX))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("CURRENCY_MISMATCH");
        assertThatThrownBy(() -> service.request(MAKER, REF, new RequestCommand(new BigDecimal("1.001"), null, null), CTX))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("INVALID_AMOUNT");
        payments.put(PaymentStatus.CAPTURED, "150.75", "SAR");
        assertThatThrownBy(() -> service.request(MAKER, REF, new RequestCommand(BigDecimal.ONE, null, null), CTX))
                .extracting(e -> ((DomainException) e).code()).isEqualTo("PAYMENT_NOT_REFUNDABLE");
    }

    @Test
    void approvalWithoutAConnectionIsRecordedAsOutsideAndAFullRefundMarksThePaymentRefunded() {
        Refund requested = service.request(MAKER, REF, new RequestCommand(new BigDecimal("150.75"), null, null), CTX);
        Refund approved = service.approve(CHECKER, requested.id(), CTX);

        assertThat(approved.status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(approved.approvedBy()).isEqualTo(CHECKER.userId());
        assertThat(approved.processingNote()).contains("outside PayOps360");
        assertThat(payments.status).isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void aPartialRefundLeavesThePaymentSettled() {
        Refund requested = service.request(MAKER, REF, new RequestCommand(new BigDecimal("10"), null, null), CTX);
        service.approve(CHECKER, requested.id(), CTX);
        assertThat(payments.status).isEqualTo(PaymentStatus.SETTLED);
    }

    @Test
    void gatewayRejectionFailsTheRefundWithTheSanitisedReason() {
        gateway.rejection = "Stripe rejected the refund (HTTP 400, charge_already_refunded)";
        Refund requested = service.request(MAKER, REF, new RequestCommand(new BigDecimal("20"), null, null), CTX);
        Refund failed = service.approve(CHECKER, requested.id(), CTX);
        assertThat(failed.status()).isEqualTo(RefundStatus.FAILED);
        assertThat(failed.failureReason()).isEqualTo(gateway.rejection);
        // A failed refund no longer claims the amount.
        assertThat(service.request(MAKER, REF, new RequestCommand(new BigDecimal("150.75"), null, null), CTX).status())
                .isEqualTo(RefundStatus.REQUESTED);
    }

    @Test
    void aPendingSubmissionIsConfirmedByTheProviderWebhook() {
        gateway.result = Optional.of(new RefundGateway.Result("re_123", false));
        Refund requested = service.request(MAKER, REF, new RequestCommand(new BigDecimal("150.75"), null, null), CTX);
        Refund submitted = service.approve(CHECKER, requested.id(), CTX);
        assertThat(submitted.status()).isEqualTo(RefundStatus.SUBMITTED);
        assertThat(submitted.externalRefundId()).isEqualTo("re_123");
        assertThat(gateway.lastKey).isEqualTo("payops-refund-" + requested.id());
        assertThat(payments.status).isEqualTo(PaymentStatus.SETTLED);

        service.providerRefund(ORG, REF, "re_123", new BigDecimal("150.75"), "SAR", false);
        assertThat(refunds.findById(ORG, requested.id()).orElseThrow().status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(payments.status).isEqualTo(PaymentStatus.REFUNDED);

        // Redelivery changes nothing.
        service.providerRefund(ORG, REF, "re_123", new BigDecimal("150.75"), "SAR", false);
        assertThat(refunds.forPayment(ORG, REF)).hasSize(1);
    }

    @Test
    void providerRefundsMadeOutsidePayOps360AreRecorded() {
        service.providerRefund(ORG, REF, "re_outside", new BigDecimal("40"), "SAR", false);
        List<Refund> recorded = refunds.forPayment(ORG, REF);
        assertThat(recorded).hasSize(1);
        assertThat(recorded.get(0).status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(recorded.get(0).requestedBy()).isNull();
        assertThat(recorded.get(0).requestedByEmail()).isEqualTo("provider");
    }

    @Test
    void aRunningTotalConfirmsSubmittedRefundsAndRecordsTheRest() {
        gateway.result = Optional.of(new RefundGateway.Result("re_a", false));
        Refund requested = service.request(MAKER, REF, new RequestCommand(new BigDecimal("50"), null, null), CTX);
        service.approve(CHECKER, requested.id(), CTX);

        service.providerRefund(ORG, REF, null, new BigDecimal("150.75"), "SAR", true);
        List<Refund> all = refunds.forPayment(ORG, REF);
        assertThat(all).extracting(Refund::status).containsOnly(RefundStatus.SUCCEEDED);
        assertThat(all).extracting(Refund::amount).usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactly(new BigDecimal("50"), new BigDecimal("100.75"));
        assertThat(payments.status).isEqualTo(PaymentStatus.REFUNDED);
    }

    // ------------------------------------------------------------------ fakes

    static final class InMemoryRefunds implements RefundRepository {

        private final Map<Long, Refund> rows = new HashMap<>();
        private final AtomicLong ids = new AtomicLong();

        @Override
        public Refund insert(Refund r) {
            Refund saved = new Refund(ids.incrementAndGet(), r.organizationId(), r.paymentReference(), r.amount(),
                    r.currency(), r.reason(), r.status(), r.requestedBy(), r.requestedByEmail(), r.approvedBy(),
                    r.approvedByEmail(), r.decidedAt(), r.externalRefundId(), r.failureReason(), r.processingNote(),
                    r.createdAt().plusNanos(ids.get()), r.updatedAt(), 0);
            rows.put(saved.id(), saved);
            return saved;
        }

        @Override
        public Refund update(Refund r) {
            Refund current = rows.get(r.id());
            if (current == null || current.version() != r.version()) {
                throw new OptimisticLockingFailureException("stale");
            }
            Refund saved = new Refund(r.id(), r.organizationId(), r.paymentReference(), r.amount(), r.currency(),
                    r.reason(), r.status(), r.requestedBy(), r.requestedByEmail(), r.approvedBy(), r.approvedByEmail(),
                    r.decidedAt(), r.externalRefundId(), r.failureReason(), r.processingNote(), r.createdAt(),
                    r.updatedAt(), r.version() + 1);
            rows.put(saved.id(), saved);
            return saved;
        }

        @Override
        public Optional<Refund> findById(long organizationId, long id) {
            return Optional.ofNullable(rows.get(id)).filter(r -> r.organizationId() == organizationId);
        }

        @Override
        public Optional<Refund> findByExternalId(long organizationId, String externalRefundId) {
            return rows.values().stream().filter(r -> externalRefundId.equals(r.externalRefundId())).findFirst();
        }

        @Override
        public List<Refund> forPayment(long organizationId, String paymentReference) {
            return rows.values().stream().filter(r -> r.paymentReference().equals(paymentReference))
                    .sorted(Comparator.comparing(Refund::id)).toList();
        }

        @Override
        public PageResult<Refund> search(long organizationId, RefundStatus status, PageQuery page) {
            List<Refund> items = new ArrayList<>(rows.values());
            return new PageResult<>(items, 0, items.size(), items.size());
        }

        @Override
        public void lockPayment(long organizationId, String paymentReference) {
        }
    }

    static final class FakePayments implements PaymentAccess {

        PaymentStatus status;
        BigDecimal amount;
        String currency;

        void put(PaymentStatus status, String amount, String currency) {
            this.status = status;
            this.amount = new BigDecimal(amount);
            this.currency = currency;
        }

        @Override
        public Optional<PaymentFacts> find(long organizationId, String reference) {
            return REF.equals(reference) ? Optional.of(new PaymentFacts(REF, status, amount, currency, "stripe-sa"))
                    : Optional.empty();
        }

        @Override
        public void transition(Actor actor, String reference, PaymentStatus target, String reason,
                               RequestContext context) {
            if (!status.canTransitionTo(target)) {
                throw new DomainException("INVALID_TRANSITION", status + " -> " + target);
            }
            status = target;
        }
    }

    static final class FakeGateway implements RefundGateway {

        Optional<Result> result = Optional.empty();
        String rejection;
        String lastKey;

        @Override
        public Optional<Result> submit(long organizationId, String providerCode, String paymentReference,
                                       BigDecimal amount, String currency, String idempotencyKey) {
            lastKey = idempotencyKey;
            if (rejection != null) {
                throw new GatewayRejected(rejection);
            }
            return result;
        }
    }
}
