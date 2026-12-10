package com.payops.payment.adapter.output.persistence;

import com.payops.payment.domain.Money;
import com.payops.payment.domain.Payment;
import com.payops.payment.domain.PaymentMethod;
import com.payops.shared.domain.ConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentPersistenceAdapterTest {

    private final PaymentJpaRepository payments = mock(PaymentJpaRepository.class);
    private final PaymentPersistenceAdapter adapter =
            new PaymentPersistenceAdapter(payments, mock(PaymentEventJpaRepository.class),
                    mock(jakarta.persistence.EntityManager.class));

    @Test
    void concurrentDuplicateIdempotencyKeyBecomesConflictNotServerError() {
        when(payments.save(any())).thenThrow(new DataIntegrityViolationException("insert failed",
                new SQLException("duplicate key value violates unique constraint \"ux_payment_idempotency\"")));
        assertThatThrownBy(() -> adapter.save(payment("idem-1")))
                .isInstanceOf(ConflictException.class)
                .hasFieldOrPropertyWithValue("code", "IDEMPOTENCY_IN_PROGRESS");
    }

    @Test
    void otherIntegrityViolationsAreNotMasked() {
        when(payments.save(any())).thenThrow(new DataIntegrityViolationException("insert failed",
                new SQLException("violates foreign key constraint \"fk_payment_provider\"")));
        assertThatThrownBy(() -> adapter.save(payment("idem-2")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static Payment payment(String key) {
        return Payment.initiate(1, key, "f".repeat(64), "ORD-1", Money.of("10", "USD"), 7, "CUS-1",
                PaymentMethod.BANK_TRANSFER, null, "SA", "api", Instant.parse("2026-12-01T00:00:00Z"));
    }
}
