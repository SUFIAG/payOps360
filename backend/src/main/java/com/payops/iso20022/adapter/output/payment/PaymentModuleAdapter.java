package com.payops.iso20022.adapter.output.payment;

import com.payops.iso20022.application.port.output.IsoPaymentSource;
import com.payops.iso20022.domain.IsoPayment;
import com.payops.payment.application.port.input.PaymentQueryUseCase;
import com.payops.payment.application.port.input.PaymentView;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.domain.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Reads payments through the payment module's query port.
 */
@Component
@RequiredArgsConstructor
class PaymentModuleAdapter implements IsoPaymentSource {

    private final PaymentQueryUseCase payments;

    @Override
    public Optional<IsoPayment> byReference(long organizationId, String reference) {
        try {
            return Optional.of(toIso(payments.get(organizationId, reference).payment()));
        } catch (NotFoundException e) {
            return Optional.empty();
        }
    }

    @Override
    public int forEachByStatusChange(long organizationId, Set<PaymentStatus> statuses, String currency, Instant from,
                                     Instant to, int maxRows, Consumer<IsoPayment> sink) {
        return payments.forEachByStatusChange(organizationId, statuses, currency, from, to, maxRows,
                view -> sink.accept(toIso(view)));
    }

    private static IsoPayment toIso(PaymentView v) {
        return new IsoPayment(v.reference(), v.merchantReference(), v.amount(), v.currency(), v.status(),
                v.failureCode(), v.createdAt(), v.statusChangedAt() == null ? v.updatedAt() : v.statusChangedAt());
    }
}
