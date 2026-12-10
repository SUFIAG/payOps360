package com.payops.fraud.application;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.fraud.application.port.input.FraudReviewUseCase.ReviewResult;
import com.payops.fraud.application.port.output.FraudCaseRepository;
import com.payops.fraud.application.port.output.PaymentHoldGateway;
import com.payops.fraud.application.service.FraudReviewService;
import com.payops.fraud.domain.CaseStatus;
import com.payops.fraud.domain.FraudCase;
import com.payops.fraud.domain.FraudDecision;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FraudReviewServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC);
    private static final Actor REVIEWER = new Actor(8, 1, "fraud@acme.test", "SUPPORT");
    private static final RequestContext CONTEXT = new RequestContext("10.0.0.1", "test");

    private final FraudCaseRepository cases = mock(FraudCaseRepository.class);
    private final PaymentHoldGateway payments = mock(PaymentHoldGateway.class);
    private final AuditTrail audit = mock(AuditTrail.class);
    private final FraudReviewService service = new FraudReviewService(cases, payments, audit, CLOCK);

    private static FraudCase fraudCase(CaseStatus status) {
        return new FraudCase(7L, 1, "PAY-1", FraudDecision.REVIEW, status, 60, 2, List.of("velocity (+60): x"),
                BigDecimal.TEN, "SAR", "cust-1", "SA", null, null, null, CLOCK.instant());
    }

    @Test
    void approveReleasesThePaymentAndIsAudited() {
        when(cases.find(1, 7)).thenReturn(Optional.of(fraudCase(CaseStatus.PENDING)));
        when(cases.decide(eq(1L), eq(7L), eq(CaseStatus.APPROVED), anyString(), eq("looks fine"), any()))
                .thenReturn(true);
        when(payments.resolve(REVIEWER, "PAY-1", true, "looks fine", CONTEXT))
                .thenReturn(new PaymentHoldGateway.HoldOutcome(true, "INITIATED", "released"));

        ReviewResult result = service.review(REVIEWER, 7, true, "  looks fine ", CONTEXT);

        assertThat(result.paymentStatus()).isEqualTo("INITIATED");
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().action()).isEqualTo(AuditAction.FRAUD_REVIEWED);
        assertThat(entry.getValue().details()).containsEntry("decision", "APPROVED");
    }

    @Test
    void declineFailsThePayment() {
        when(cases.find(1, 7)).thenReturn(Optional.of(fraudCase(CaseStatus.PENDING)));
        when(cases.decide(anyLong(), anyLong(), eq(CaseStatus.DECLINED), anyString(), anyString(), any()))
                .thenReturn(true);
        when(payments.resolve(REVIEWER, "PAY-1", false, "stolen card", CONTEXT))
                .thenReturn(new PaymentHoldGateway.HoldOutcome(true, "FAILED", "failed"));
        assertThat(service.review(REVIEWER, 7, false, "stolen card", CONTEXT).paymentStatus()).isEqualTo("FAILED");
    }

    @Test
    void noteIsRequired() {
        assertThatThrownBy(() -> service.review(REVIEWER, 7, true, " ", CONTEXT))
                .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("code", "NOTE_REQUIRED");
        verifyNoInteractions(cases, payments, audit);
    }

    @Test
    void reviewedCaseCannotBeReviewedTwice() {
        when(cases.find(1, 7)).thenReturn(Optional.of(fraudCase(CaseStatus.APPROVED)));
        assertThatThrownBy(() -> service.review(REVIEWER, 7, false, "n", CONTEXT))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(payments, audit);
    }

    @Test
    void concurrentDecisionLoses() {
        when(cases.find(1, 7)).thenReturn(Optional.of(fraudCase(CaseStatus.PENDING)));
        when(cases.decide(anyLong(), anyLong(), any(), anyString(), anyString(), any())).thenReturn(false);
        assertThatThrownBy(() -> service.review(REVIEWER, 7, true, "n", CONTEXT))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(payments);
    }

    @Test
    void blockedAndShadowCasesAreNotReviewable() {
        when(cases.find(1, 7)).thenReturn(Optional.of(fraudCase(CaseStatus.BLOCKED)));
        assertThatThrownBy(() -> service.review(REVIEWER, 7, true, "n", CONTEXT))
                .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("code", "CASE_NOT_REVIEWABLE");
        when(cases.find(1, 7)).thenReturn(Optional.of(fraudCase(CaseStatus.SHADOW)));
        assertThatThrownBy(() -> service.review(REVIEWER, 7, true, "n", CONTEXT))
                .isInstanceOf(DomainException.class);
        verify(payments, org.mockito.Mockito.never()).resolve(any(), anyString(), anyBoolean(), anyString(), any());
    }

    @Test
    void unknownCaseIsNotFound() {
        when(cases.find(1, 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.review(REVIEWER, 7, true, "n", CONTEXT))
                .isInstanceOf(NotFoundException.class);
    }
}
