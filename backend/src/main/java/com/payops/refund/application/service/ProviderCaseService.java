package com.payops.refund.application.service;

import com.payops.refund.application.port.input.ProviderCaseUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;

/** Entry point for provider-reported refunds and disputes; joins the caller's transaction. */
@Service
@RequiredArgsConstructor
@Transactional
public class ProviderCaseService implements ProviderCaseUseCase {

    private final RefundService refunds;
    private final DisputeService disputes;

    @Override
    public void refundSucceeded(long organizationId, String paymentReference, String externalRefundId,
                                BigDecimal amount, String currency, boolean cumulative) {
        refunds.providerRefund(organizationId, paymentReference, externalRefundId, amount, currency, cumulative);
    }

    @Override
    public void disputeOpened(long organizationId, String paymentReference, String externalDisputeId,
                              String reasonCode, BigDecimal amount, String currency, Instant dueBy) {
        disputes.providerOpened(organizationId, paymentReference, externalDisputeId, reasonCode, amount, currency,
                dueBy);
    }

    @Override
    public void disputeClosed(long organizationId, String paymentReference, String externalDisputeId,
                              String reasonCode, BigDecimal amount, String currency, boolean won) {
        disputes.providerClosed(organizationId, paymentReference, externalDisputeId, reasonCode, amount, currency,
                won);
    }
}
