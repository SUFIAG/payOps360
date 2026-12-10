package com.payops.payment.application;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.payment.application.port.input.PaymentCommandUseCase.IngestCommand;
import com.payops.payment.application.port.input.PaymentCommandUseCase.IngestResult;
import com.payops.payment.application.port.output.CounterpartyScreeningPort;
import com.payops.payment.application.port.output.PaymentRepository;
import com.payops.payment.application.port.output.PaymentSignalPort;
import com.payops.payment.application.port.output.ProviderDirectory;
import com.payops.payment.application.port.output.ProviderRoutingPort;
import com.payops.payment.application.port.output.RiskScoringPort;
import com.payops.payment.application.service.PaymentService;
import com.payops.payment.application.service.PaymentSettings;
import com.payops.payment.domain.PaymentMethod;
import com.payops.payment.domain.PaymentStatus;
import com.payops.payment.domain.RiskAssessment;
import com.payops.shared.application.Actor;
import com.payops.shared.application.LiveEventPublisher;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Smart routing wiring in the payment service: AUTO payments ask the routing port, explicit ones do not. */
class PaymentSmartRoutingTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC);
    private static final Actor ACTOR = new Actor(3, 1, "ops@acme.test", "ADMIN");
    private static final RequestContext CONTEXT = new RequestContext("10.0.0.1", "test");

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final ProviderDirectory providers = mock(ProviderDirectory.class);
    private final RiskScoringPort risk = mock(RiskScoringPort.class);
    private final ProviderRoutingPort routing = mock(ProviderRoutingPort.class);
    private final CounterpartyScreeningPort screening = mock(CounterpartyScreeningPort.class);
    private final PaymentService service = new PaymentService(payments, providers, risk,
            mock(PaymentSignalPort.class), mock(LiveEventPublisher.class), com.payops.shared.application.MerchantEventPublisher.NONE, mock(AuditTrail.class),
            new PaymentSettings(Map.of()), screening, CLOCK);

    @BeforeEach
    void setUp() {
        when(providers.findByCode(1, "stripe")).thenReturn(Optional.of(new ProviderDirectory.ProviderRef(7, "stripe", "Stripe", true)));
        when(providers.findByCode(1, "checkout")).thenReturn(Optional.of(new ProviderDirectory.ProviderRef(8, "checkout", "Checkout", true)));
        when(providers.findById(anyLong(), anyLong())).thenAnswer(inv -> Optional.of(
                (long) inv.getArgument(1) == 7L ? new ProviderDirectory.ProviderRef(7, "stripe", "Stripe", true)
                        : new ProviderDirectory.ProviderRef(8, "checkout", "Checkout", true)));
        when(risk.assess(any())).thenReturn(RiskAssessment.none());
        when(screening.screen(anyLong(), any(), any(), any())).thenReturn(
                new CounterpartyScreeningPort.Outcome(com.payops.payment.domain.PaymentScreeningStatus.CLEAR, 0, ""));
        when(payments.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service.setProviderRouting(routing);
    }

    private static IngestCommand command(String provider, PaymentStatus outcome, String failureCode) {
        return new IngestCommand("idem-1", "M-1", new BigDecimal("120.00"), "SAR", provider, "CUS-1",
                PaymentMethod.BANK_TRANSFER, null, "SA", outcome, failureCode, null, null);
    }

    @Test
    void autoPaymentIsRoutedAndTheDecisionLinked() {
        when(routing.route(any())).thenReturn(new ProviderRoutingPort.Route(55, "checkout", false));
        IngestResult result = service.ingest(ACTOR, command("AUTO", null, null), CONTEXT);

        assertThat(result.payment().providerCode()).isEqualTo("checkout");
        ArgumentCaptor<ProviderRoutingPort.RouteRequest> request = ArgumentCaptor.forClass(ProviderRoutingPort.RouteRequest.class);
        verify(routing).route(request.capture());
        assertThat(request.getValue().routingKey()).isEqualTo("idem-1");
        assertThat(request.getValue().currency()).isEqualTo("SAR");
        verify(routing).recordRouted(eq(ACTOR), eq(55L), anyString(), eq(CONTEXT));
    }

    @Test
    void omittedProviderAlsoMeansAuto() {
        when(routing.route(any())).thenReturn(new ProviderRoutingPort.Route(56, "stripe", false));
        assertThat(service.ingest(ACTOR, command(null, null, null), CONTEXT).payment().providerCode()).isEqualTo("stripe");
    }

    @Test
    void failoverMakesThePaymentPendingOnTheNextProvider() {
        when(routing.route(any())).thenReturn(new ProviderRoutingPort.Route(57, "checkout", true));
        IngestResult result = service.ingest(ACTOR, command("AUTO", PaymentStatus.FAILED, "PROCESSOR_TIMEOUT"), CONTEXT);

        ArgumentCaptor<ProviderRoutingPort.RouteRequest> request = ArgumentCaptor.forClass(ProviderRoutingPort.RouteRequest.class);
        verify(routing).route(request.capture());
        assertThat(request.getValue().reportedFailureCode()).isEqualTo("PROCESSOR_TIMEOUT");
        assertThat(result.payment().providerCode()).isEqualTo("checkout");
        assertThat(result.payment().status()).isEqualTo(PaymentStatus.INITIATED);
    }

    @Test
    void explicitProviderBypassesRouting() {
        IngestResult result = service.ingest(ACTOR, command("stripe", null, null), CONTEXT);
        assertThat(result.payment().providerCode()).isEqualTo("stripe");
        verifyNoInteractions(routing);
    }

    @Test
    void withoutARoutingModuleAutoIsRejected() {
        service.setProviderRouting(null);
        assertThatThrownBy(() -> service.ingest(ACTOR, command("AUTO", null, null), CONTEXT))
                .isInstanceOf(DomainException.class).hasMessageContaining("not available");
    }

    @Test
    void autoDetection() {
        assertThat(ProviderRoutingPort.isAuto(null)).isTrue();
        assertThat(ProviderRoutingPort.isAuto(" ")).isTrue();
        assertThat(ProviderRoutingPort.isAuto("auto")).isTrue();
        assertThat(ProviderRoutingPort.isAuto("stripe")).isFalse();
    }
}
