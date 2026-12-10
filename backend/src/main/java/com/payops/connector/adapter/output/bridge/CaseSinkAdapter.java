package com.payops.connector.adapter.output.bridge;

import com.payops.connector.application.port.output.CaseSink;
import com.payops.connector.domain.MinorUnits;
import com.payops.connector.domain.NormalizedEvent;
import com.payops.refund.application.port.input.ProviderCaseUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/** Hands provider refund and dispute events to the refund module through its input port. */
@Component
@RequiredArgsConstructor
class CaseSinkAdapter implements CaseSink {

    private final ProviderCaseUseCase cases;

    @Override
    public void refundReported(long organizationId, String paymentReference, NormalizedEvent.RefundInfo refund,
                               String currency) {
        requireCurrency(currency);
        cases.refundSucceeded(organizationId, paymentReference, refund.externalRefundId(),
                MinorUnits.toDecimal(refund.amountMinor(), currency), currency, refund.cumulative());
    }

    @Override
    public void disputeOpened(long organizationId, String paymentReference, NormalizedEvent.DisputeInfo dispute,
                              String fallbackCurrency) {
        String currency = dispute.currency() == null ? fallbackCurrency : dispute.currency();
        cases.disputeOpened(organizationId, paymentReference, dispute.externalDisputeId(), dispute.reasonCode(),
                amount(dispute, currency), currency, dispute.dueBy());
    }

    @Override
    public void disputeResolved(long organizationId, String paymentReference, NormalizedEvent.DisputeInfo dispute,
                                String fallbackCurrency) {
        String currency = dispute.currency() == null ? fallbackCurrency : dispute.currency();
        cases.disputeClosed(organizationId, paymentReference, dispute.externalDisputeId(), dispute.reasonCode(),
                amount(dispute, currency), currency, Boolean.TRUE.equals(dispute.won()));
    }

    private static BigDecimal amount(NormalizedEvent.DisputeInfo dispute, String currency) {
        requireCurrency(currency);
        if (dispute.externalDisputeId() == null || dispute.amountMinor() == null || dispute.amountMinor() <= 0) {
            throw new com.payops.shared.domain.DomainException("INVALID_DISPUTE_EVENT",
                    "Dispute event without an id or amount");
        }
        return MinorUnits.toDecimal(dispute.amountMinor(), currency);
    }

    private static void requireCurrency(String currency) {
        if (currency == null) {
            throw new com.payops.shared.domain.DomainException("INVALID_EVENT", "Event carries no currency");
        }
    }
}
