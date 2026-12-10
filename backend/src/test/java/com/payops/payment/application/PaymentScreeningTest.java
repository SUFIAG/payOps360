package com.payops.payment.application;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.payment.application.port.input.PaymentCommandUseCase.IngestCommand;
import com.payops.payment.application.port.input.PaymentCommandUseCase.IngestResult;
import com.payops.payment.application.port.input.PaymentCommandUseCase.ScreeningDecisionResult;
import com.payops.payment.application.port.output.CounterpartyScreeningPort;
import com.payops.payment.application.port.output.PaymentRepository;
import com.payops.payment.application.port.output.PaymentSignalPort;
import com.payops.payment.application.port.output.ProviderDirectory;
import com.payops.payment.application.port.output.RiskScoringPort;
import com.payops.payment.application.service.PaymentService;
import com.payops.payment.application.service.PaymentSettings;
import com.payops.payment.domain.Money;
import com.payops.payment.domain.Payment;
import com.payops.payment.domain.PaymentMethod;
import com.payops.payment.domain.PaymentScreeningStatus;
import com.payops.payment.domain.PaymentStatus;
import com.payops.payment.domain.RiskAssessment;
import com.payops.shared.application.Actor;
import com.payops.shared.application.LiveEventPublisher;
import com.payops.shared.application.RequestContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PaymentScreeningTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC);
    private static final Actor ACTOR = new Actor(3, 1, "ops@acme.test", "ADMIN");
    private static final RequestContext CONTEXT = new RequestContext("10.0.0.1", "test");

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final ProviderDirectory providers = mock(ProviderDirectory.class);
    private final RiskScoringPort risk = mock(RiskScoringPort.class);
    private final PaymentSignalPort signals = mock(PaymentSignalPort.class);
    private final CounterpartyScreeningPort screening = mock(CounterpartyScreeningPort.class);
    private final PaymentService service = new PaymentService(payments, providers, risk, signals,
            mock(LiveEventPublisher.class), com.payops.shared.application.MerchantEventPublisher.NONE, mock(AuditTrail.class), new PaymentSettings(Map.of()), screening, CLOCK);

    @BeforeEach
    void setUp() {
        ProviderDirectory.ProviderRef provider = new ProviderDirectory.ProviderRef(7, "stripe", "Stripe", true);
        when(providers.findByCode(1, "stripe")).thenReturn(Optional.of(provider));
        when(providers.findById(anyLong(), anyLong())).thenReturn(Optional.of(provider));
        when(risk.assess(any())).thenReturn(RiskAssessment.none());
        when(payments.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void counterpartyIsScreenedAndAHitRaisesAnAlert() {
        when(screening.screen(eq(1L), anyString(), eq("Saddam Hussein"), eq("SA")))
                .thenReturn(new CounterpartyScreeningPort.Outcome(PaymentScreeningStatus.POTENTIAL_MATCH, 1,
                        "OFAC_SDN 2674 (100%)"));
        IngestResult result = service.ingest(ACTOR, command("Saddam Hussein", "SA"), CONTEXT);

        assertThat(result.payment().screeningStatus()).isEqualTo(PaymentScreeningStatus.POTENTIAL_MATCH);
        verify(signals).screeningHit(eq(1L), eq(7L), any(), eq("OFAC_SDN 2674 (100%)"));
    }

    @Test
    void screeningFailureNeverBlocksIngest() {
        when(screening.screen(anyLong(), anyString(), any(), any())).thenThrow(new IllegalStateException("boom"));
        IngestResult result = service.ingest(ACTOR, command("Anyone", "SA"), CONTEXT);

        assertThat(result.payment().screeningStatus()).isEqualTo(PaymentScreeningStatus.NOT_SCREENED);
        verify(signals, never()).screeningHit(anyLong(), anyLong(), any(), any());
    }

    @Test
    void paymentWithoutNameOrCountryIsNotScreened() {
        IngestResult result = service.ingest(ACTOR, command(null, null), CONTEXT);
        assertThat(result.payment().screeningStatus()).isNull();
        verifyNoInteractions(screening);
    }

    @Test
    void confirmedMatchCancelsAnInFlightPayment() {
        Payment payment = payment(PaymentScreeningStatus.POTENTIAL_MATCH);
        when(payments.findByReference(1, payment.reference())).thenReturn(Optional.of(payment));

        ScreeningDecisionResult result = service.applyScreeningDecision(ACTOR, payment.reference(), true, CONTEXT);

        assertThat(result.statusChanged()).isTrue();
        assertThat(result.payment().status()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(result.payment().screeningStatus()).isEqualTo(PaymentScreeningStatus.CONFIRMED_MATCH);
        assertThat(result.payment().failureCode()).isNull();
    }

    @Test
    void confirmedMatchOnASettledPaymentKeepsItsStatus() {
        Payment payment = payment(PaymentScreeningStatus.POTENTIAL_MATCH);
        payment.transitionTo(PaymentStatus.AUTHORIZED, "x", null, null, null, "t", CLOCK.instant());
        payment.transitionTo(PaymentStatus.CAPTURED, "x", null, null, null, "t", CLOCK.instant());
        payment.transitionTo(PaymentStatus.SETTLED, "x", null, null, null, "t", CLOCK.instant());
        when(payments.findByReference(1, payment.reference())).thenReturn(Optional.of(payment));

        ScreeningDecisionResult result = service.applyScreeningDecision(ACTOR, payment.reference(), true, CONTEXT);

        assertThat(result.statusChanged()).isFalse();
        assertThat(result.payment().status()).isEqualTo(PaymentStatus.SETTLED);
        assertThat(result.payment().screeningStatus()).isEqualTo(PaymentScreeningStatus.CONFIRMED_MATCH);
        assertThat(result.note()).contains("SETTLED");
    }

    @Test
    void capturedPaymentIsFailedBecauseItCannotBeCancelled() {
        Payment payment = payment(PaymentScreeningStatus.POTENTIAL_MATCH);
        payment.transitionTo(PaymentStatus.AUTHORIZED, "x", null, null, null, "t", CLOCK.instant());
        payment.transitionTo(PaymentStatus.CAPTURED, "x", null, null, null, "t", CLOCK.instant());
        when(payments.findByReference(1, payment.reference())).thenReturn(Optional.of(payment));

        ScreeningDecisionResult result = service.applyScreeningDecision(ACTOR, payment.reference(), true, CONTEXT);

        assertThat(result.payment().status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(result.payment().failureCode()).isEqualTo("SANCTIONS_MATCH");
    }

    @Test
    void clearingResetsOnlyAPotentialMatch() {
        Payment payment = payment(PaymentScreeningStatus.POTENTIAL_MATCH);
        when(payments.findByReference(1, payment.reference())).thenReturn(Optional.of(payment));
        assertThat(service.applyScreeningDecision(ACTOR, payment.reference(), false, CONTEXT).payment()
                .screeningStatus()).isEqualTo(PaymentScreeningStatus.CLEAR);
    }

    @Test
    void fingerprintIncludesCounterpartyOnlyWhenPresent() {
        IngestCommand legacy = new IngestCommand("k", "ORD", BigDecimal.TEN, "SAR", "stripe", "CUS-1",
                PaymentMethod.BANK_TRANSFER, null, "SA", null, null, null, null);
        assertThat(command(null, "SA").fingerprint()).isEqualTo(legacy.fingerprint());
        assertThat(command("Someone", "SA").fingerprint()).isNotEqualTo(legacy.fingerprint());
    }

    private static IngestCommand command(String counterparty, String country) {
        return new IngestCommand("k", "ORD", BigDecimal.TEN, "SAR", "stripe", "CUS-1", PaymentMethod.BANK_TRANSFER,
                null, country, null, null, null, null, counterparty);
    }

    private static Payment payment(PaymentScreeningStatus status) {
        Payment payment = Payment.initiate(1, null, null, "ORD", Money.of("10", "SAR"), 7, "CUS-1",
                PaymentMethod.BANK_TRANSFER, null, "SA", "api", CLOCK.instant());
        payment.recordScreening(status);
        return payment;
    }
}
