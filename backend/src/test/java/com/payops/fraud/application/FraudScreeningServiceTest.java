package com.payops.fraud.application;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.fraud.application.port.input.FraudScreeningUseCase.Request;
import com.payops.fraud.application.port.input.FraudScreeningUseCase.Verdict;
import com.payops.fraud.application.port.output.FraudCaseRepository;
import com.payops.fraud.application.port.output.FraudListRepository;
import com.payops.fraud.application.port.output.FraudRuleSetRepository;
import com.payops.fraud.application.port.output.PaymentHistoryReader;
import com.payops.fraud.application.port.output.TenantTimeZone;
import com.payops.fraud.application.service.FraudScreeningService;
import com.payops.fraud.domain.CaseStatus;
import com.payops.fraud.domain.FraudCase;
import com.payops.fraud.domain.FraudDecision;
import com.payops.fraud.domain.FraudListEntry;
import com.payops.fraud.domain.FraudRule;
import com.payops.fraud.domain.FraudRuleSet;
import com.payops.fraud.domain.FraudRuleType;
import com.payops.fraud.domain.FraudThresholds;
import com.payops.fraud.domain.ListKind;
import com.payops.fraud.domain.ListType;
import com.payops.fraud.domain.RuleMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FraudScreeningServiceTest {

    // 19:30 UTC = 22:30 in Riyadh
    private static final Instant AT = Instant.parse("2026-12-09T19:30:00Z");

    private final FraudRuleSetRepository ruleSets = mock(FraudRuleSetRepository.class);
    private final FraudListRepository lists = mock(FraudListRepository.class);
    private final FraudCaseRepository cases = mock(FraudCaseRepository.class);
    private final PaymentHistoryReader history = mock(PaymentHistoryReader.class);
    private final TenantTimeZone zones = mock(TenantTimeZone.class);
    private final AuditTrail audit = mock(AuditTrail.class);
    private final FraudScreeningService service = new FraudScreeningService(ruleSets, lists, cases, history, zones,
            audit);

    @BeforeEach
    void setUp() {
        when(lists.active(anyLong(), any())).thenReturn(List.of());
        when(zones.of(anyLong())).thenReturn(ZoneId.of("Asia/Riyadh"));
        when(cases.insert(any())).thenAnswer(inv -> {
            FraudCase c = inv.getArgument(0);
            return new FraudCase(99L, c.organizationId(), c.paymentReference(), c.decision(), c.status(), c.score(),
                    c.ruleSetVersion(), c.reasons(), c.amount(), c.currency(), c.customerRef(), c.country(), null,
                    null, null, c.createdAt());
        });
    }

    private static Request request(String amount) {
        return new Request(1, "PAY-1", "cust-1", new BigDecimal(amount), "sar", "SA", null, "a@b.com", 20, AT, 5,
                "ops@acme.test");
    }

    private void ruleSet(FraudRule... rules) {
        when(ruleSets.latest(1)).thenReturn(Optional.of(new FraudRuleSet(1, 4, List.of(rules),
                new FraudThresholds(50, 80), null, "t", AT)));
    }

    private static FraudRule velocity(int weight, RuleMode mode) {
        return new FraudRule("v", "velocity", FraudRuleType.VELOCITY_COUNT, weight, true, mode, new BigDecimal("2"),
                60, null, null, null, null);
    }

    @Test
    void noRulesAndNoListsAllowsWithoutQueries() {
        when(ruleSets.latest(1)).thenReturn(Optional.empty());
        Verdict v = service.screen(request("100"));
        assertThat(v.decision()).isEqualTo("ALLOW");
        assertThat(v.ruleSetVersion()).isNull();
        verifyNoInteractions(history, cases, audit);
    }

    @Test
    void reviewOpensAPendingCaseAndIsAudited() {
        ruleSet(velocity(60, RuleMode.ACTIVE));
        when(history.velocity(eq(1L), eq("cust-1"), eq("SAR"), eq(AT.minusSeconds(3600)), eq(AT)))
                .thenReturn(new PaymentHistoryReader.Velocity(2, new BigDecimal("50")));

        Verdict v = service.screen(request("100"));

        assertThat(v.decision()).isEqualTo("REVIEW");
        assertThat(v.score()).isEqualTo(60);
        assertThat(v.ruleSetVersion()).isEqualTo(4);
        ArgumentCaptor<FraudCase> saved = ArgumentCaptor.forClass(FraudCase.class);
        verify(cases).insert(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(CaseStatus.PENDING);
        assertThat(saved.getValue().currency()).isEqualTo("SAR");
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().action()).isEqualTo(AuditAction.FRAUD_DECISION);
        assertThat(entry.getValue().details()).containsEntry("decision", "REVIEW").containsEntry("caseId", "99");
    }

    @Test
    void blockOpensABlockedCase() {
        ruleSet(velocity(90, RuleMode.ACTIVE));
        when(history.velocity(anyLong(), anyString(), anyString(), any(), any()))
                .thenReturn(new PaymentHistoryReader.Velocity(5, BigDecimal.ZERO));
        Verdict v = service.screen(request("100"));
        assertThat(v.decision()).isEqualTo("BLOCK");
        ArgumentCaptor<FraudCase> saved = ArgumentCaptor.forClass(FraudCase.class);
        verify(cases).insert(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(CaseStatus.BLOCKED);
    }

    @Test
    void allowIsNeitherRecordedNorAudited() {
        ruleSet(velocity(90, RuleMode.ACTIVE));
        when(history.velocity(anyLong(), anyString(), anyString(), any(), any()))
                .thenReturn(new PaymentHistoryReader.Velocity(0, BigDecimal.ZERO));
        assertThat(service.screen(request("100")).decision()).isEqualTo("ALLOW");
        verifyNoInteractions(cases, audit);
    }

    @Test
    void shadowEscalationIsRecordedButNotEnforcedOrAudited() {
        ruleSet(velocity(90, RuleMode.SHADOW));
        when(history.velocity(anyLong(), anyString(), anyString(), any(), any()))
                .thenReturn(new PaymentHistoryReader.Velocity(5, BigDecimal.ZERO));
        Verdict v = service.screen(request("100"));
        assertThat(v.decision()).isEqualTo("ALLOW");
        ArgumentCaptor<FraudCase> saved = ArgumentCaptor.forClass(FraudCase.class);
        verify(cases).insert(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(CaseStatus.SHADOW);
        assertThat(saved.getValue().decision()).isEqualTo(FraudDecision.BLOCK);
        verifyNoInteractions(audit);
    }

    @Test
    void velocityWindowsAreQueriedOncePerDistinctWindow() {
        FraudRule count = velocity(10, RuleMode.ACTIVE);
        FraudRule amount = new FraudRule("a", "amount", FraudRuleType.VELOCITY_AMOUNT, 10, true, RuleMode.ACTIVE,
                new BigDecimal("1000"), 60, null, null, null, null);
        ruleSet(count, amount);
        when(history.velocity(anyLong(), anyString(), anyString(), any(), any()))
                .thenReturn(new PaymentHistoryReader.Velocity(0, BigDecimal.ZERO));
        service.screen(request("100"));
        verify(history, times(1)).velocity(anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    void unusualHourUsesTheOrganisationTimeZone() {
        ruleSet(new FraudRule("h", "late", FraudRuleType.UNUSUAL_HOUR, 60, true, RuleMode.ACTIVE, null, null, null,
                null, 22, 23));
        assertThat(service.screen(request("1")).decision()).isEqualTo("REVIEW"); // 22:30 Riyadh
    }

    @Test
    void emailDomainBlockListApplies() {
        when(ruleSets.latest(1)).thenReturn(Optional.empty());
        when(lists.active(anyLong(), any())).thenReturn(List.of(new FraudListEntry(1L, 1, ListType.BLOCK,
                ListKind.EMAIL_DOMAIN, "b.com", null, null, "t", AT)));
        assertThat(service.screen(request("1")).decision()).isEqualTo("BLOCK");
    }

    @Test
    void internalFailureAllowsThePayment() {
        when(ruleSets.latest(1)).thenThrow(new IllegalStateException("db down"));
        Verdict v = service.screen(request("1"));
        assertThat(v.decision()).isEqualTo("ALLOW");
        assertThat(v.reasons()).containsExactly("Fraud evaluation unavailable");
        verify(audit, never()).record(any());
    }
}
