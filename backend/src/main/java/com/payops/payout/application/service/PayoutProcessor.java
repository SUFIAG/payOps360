package com.payops.payout.application.service;

import com.payops.audit.domain.AuditAction;
import com.payops.payout.application.port.input.PayoutProcessingUseCase;
import com.payops.payout.application.port.output.BeneficiaryRepository;
import com.payops.payout.application.port.output.PayoutGateway;
import com.payops.payout.application.port.output.PayoutRepository;
import com.payops.payout.domain.Beneficiary;
import com.payops.payout.domain.PayoutBatch;
import com.payops.payout.domain.PayoutBatchStatus;
import com.payops.payout.domain.PayoutItem;
import com.payops.payout.domain.PayoutItemStatus;
import com.payops.payout.domain.RetryPolicy;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Executes approved batches. Each step is its own short transaction and no transaction is held
 * open while the gateway is called. Items are claimed atomically (so two runs never send the
 * same item at once) and sent with a stable idempotency key (so a re-send after a crash or a
 * timeout cannot pay twice).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PayoutProcessor implements PayoutProcessingUseCase {

    private static final int BATCHES_PER_RUN = 50;

    private final PayoutRepository payouts;
    private final BeneficiaryRepository beneficiaries;
    private final PayoutGateway gateway;
    private final PayoutAudit audit;
    private final PayoutLimits limits;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public int processDue() {
        startApprovedBatches();
        Instant now = clock.instant();
        List<PayoutItem> claimed = transactions.execute(tx -> payouts.claimDueItems(now,
                now.minus(limits.processingLease()), limits.claimSize()));
        Map<Long, String> batchReferences = new LinkedHashMap<>();
        for (PayoutItem item : claimed == null ? List.<PayoutItem>of() : claimed) {
            try {
                send(item, batchReferences);
            } catch (RuntimeException e) {
                // Left PROCESSING: the lease expires and the item is claimed again with the same key.
                log.error("Payout item {} could not be processed; it will be retried", item.id(), e);
            }
        }
        finishBatches();
        return claimed == null ? 0 : claimed.size();
    }

    private void startApprovedBatches() {
        for (PayoutBatch batch : payouts.approvedBatches(BATCHES_PER_RUN)) {
            try {
                transactions.executeWithoutResult(tx -> payouts.updateBatch(batch.startProcessing(clock.instant())));
            } catch (OptimisticLockingFailureException e) {
                log.debug("Payout batch {} was started concurrently", batch.reference());
            }
        }
    }

    private void send(PayoutItem item, Map<Long, String> batchReferences) {
        Actor system = Actor.system(item.organizationId());
        Optional<Beneficiary> beneficiary = beneficiaries.findById(item.organizationId(), item.beneficiaryId());
        if (beneficiary.isPresent() && beneficiary.get().blocksPayout()) {
            record(system, item.failed("SANCTIONS_HOLD", "The beneficiary has an unresolved or confirmed sanctions "
                    + "match (" + beneficiary.get().screeningStatus() + ")", clock.instant()));
            return;
        }
        String batchReference = batchReferences.computeIfAbsent(item.batchId(), id -> item.endToEndId()
                .substring(0, Math.max(item.endToEndId().lastIndexOf('-'), 0)));
        PayoutGateway.Instruction instruction = new PayoutGateway.Instruction(item.idempotencyKey(),
                item.organizationId(), batchReference, item.endToEndId(), item.beneficiaryName(), item.iban(),
                item.country(), item.amount(), item.currency(), item.remittance());
        PayoutItem outcome;
        try {
            PayoutGateway.Result result = gateway.send(instruction);
            outcome = result.pending() ? item.submitted(result.externalId(), clock.instant())
                    : result.accepted() ? item.succeeded(result.externalId(), clock.instant())
                    : item.failed(result.failureCode(), result.failureReason(), clock.instant());
        } catch (PayoutGateway.TransientFailure e) {
            Instant now = clock.instant();
            if (RetryPolicy.exhausted(item.attempts(), limits.maxAttempts())) {
                outcome = item.failed(e.code(), e.getMessage() + " (gave up after " + item.attempts()
                        + " attempts)", now);
            } else {
                outcome = item.retryAt(RetryPolicy.nextAttempt(now, item.attempts(), limits.retryBackoff()),
                        e.code(), e.getMessage(), now);
            }
        }
        record(system, outcome);
    }

    private void record(Actor system, PayoutItem outcome) {
        transactions.executeWithoutResult(tx -> {
            payouts.updateItem(outcome);
            if (outcome.status() == PayoutItemStatus.FAILED) {
                Map<String, String> details = new LinkedHashMap<>();
                details.put("batchId", String.valueOf(outcome.batchId()));
                details.put("endToEndId", outcome.endToEndId());
                details.put("amount", outcome.amount().toPlainString());
                details.put("currency", outcome.currency());
                details.put("failureCode", outcome.failureCode() == null ? "UNKNOWN" : outcome.failureCode());
                audit.record(system, AuditAction.PAYOUT_FAILED, "PAYOUT_ITEM", String.valueOf(outcome.id()),
                        RequestContext.internal(), details);
            }
        });
    }

    private void finishBatches() {
        for (PayoutBatch batch : payouts.finishableBatches(BATCHES_PER_RUN)) {
            try {
                transactions.executeWithoutResult(tx -> {
                    int[] counts = payouts.outcomeCounts(batch.organizationId(), batch.id());
                    PayoutBatch finished = payouts.updateBatch(batch.finish(counts[0], counts[1], clock.instant()));
                    Map<String, String> details = new LinkedHashMap<>();
                    details.put("reference", finished.reference());
                    details.put("status", finished.status().name());
                    details.put("succeeded", String.valueOf(counts[0]));
                    details.put("failed", String.valueOf(counts[1]));
                    AuditAction action = finished.status() == PayoutBatchStatus.FAILED ? AuditAction.PAYOUT_FAILED
                            : AuditAction.PAYOUT_COMPLETED;
                    audit.record(Actor.system(batch.organizationId()), action, "PAYOUT_BATCH",
                            String.valueOf(batch.id()), RequestContext.internal(), details);
                });
            } catch (OptimisticLockingFailureException e) {
                log.debug("Payout batch {} was finished concurrently", batch.reference());
            }
        }
    }
}
