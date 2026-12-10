package com.payops.schedule.adapter.output.bridge;

import com.payops.payment.application.port.input.PaymentCommandUseCase;
import com.payops.payment.application.port.input.PaymentQueryUseCase;
import com.payops.schedule.application.port.output.ScheduledPaymentPort;
import com.payops.schedule.domain.PaymentTemplate;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates scheduled payments through the payment module's input port, in a new transaction:
 * a refused payment must not roll back the runner's bookkeeping, and a committed payment
 * survives a later rollback of the runner (the idempotency key then replays it).
 */
@Component
class ScheduledPaymentAdapter implements ScheduledPaymentPort {

    private final PaymentCommandUseCase commands;
    private final PaymentQueryUseCase queries;
    private final TransactionTemplate requiresNew;

    ScheduledPaymentAdapter(PaymentCommandUseCase commands, PaymentQueryUseCase queries,
                            PlatformTransactionManager transactionManager) {
        this.commands = commands;
        this.queries = queries;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public boolean providerExists(long organizationId, String providerCode) {
        return queries.providerIdFor(organizationId, providerCode).isPresent();
    }

    @Override
    public String create(Actor actor, String idempotencyKey, String merchantReference, PaymentTemplate t) {
        try {
            return requiresNew.execute(tx -> commands.ingest(actor, new PaymentCommandUseCase.IngestCommand(
                    idempotencyKey, merchantReference, t.amount(), t.currency(), t.providerCode(), t.customerRef(),
                    t.method(), null, t.country(), null, null, null, null), RequestContext.internal())
                    .payment().reference());
        } catch (DomainException e) {
            throw new PaymentRejected(e.code() + ": " + e.getMessage(), e);
        }
    }
}
