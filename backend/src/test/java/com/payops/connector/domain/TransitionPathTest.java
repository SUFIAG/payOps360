package com.payops.connector.domain;

import com.payops.payment.domain.PaymentStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static com.payops.payment.domain.PaymentStatus.AUTHORIZED;
import static com.payops.payment.domain.PaymentStatus.CANCELLED;
import static com.payops.payment.domain.PaymentStatus.CAPTURED;
import static com.payops.payment.domain.PaymentStatus.CHARGEBACK;
import static com.payops.payment.domain.PaymentStatus.FAILED;
import static com.payops.payment.domain.PaymentStatus.INITIATED;
import static com.payops.payment.domain.PaymentStatus.RETRY_IN_PROGRESS;
import static com.payops.payment.domain.PaymentStatus.RETRY_PENDING;
import static com.payops.payment.domain.PaymentStatus.SETTLED;
import static org.assertj.core.api.Assertions.assertThat;

class TransitionPathTest {

    private static java.util.List<PaymentStatus> path(PaymentStatus from, PaymentStatus to) {
        return TransitionPath.shortest(from, to, PaymentStatus::allowedTransitions);
    }

    @Test
    void walksIntermediateStatesOnTheShortestRoute() {
        assertThat(path(INITIATED, SETTLED)).containsExactly(AUTHORIZED, CAPTURED, SETTLED);
        assertThat(path(INITIATED, CAPTURED)).containsExactly(AUTHORIZED, CAPTURED);
        assertThat(path(AUTHORIZED, SETTLED)).containsExactly(CAPTURED, SETTLED);
        assertThat(path(INITIATED, FAILED)).containsExactly(FAILED);
        assertThat(path(SETTLED, CHARGEBACK)).containsExactly(CHARGEBACK);
    }

    @Test
    void aSuccessAfterADeclineGoesThroughTheRetryStates() {
        assertThat(path(FAILED, AUTHORIZED)).containsExactly(RETRY_PENDING, RETRY_IN_PROGRESS, AUTHORIZED);
    }

    @Test
    void staleOrIllegalTargetsHaveNoPath() {
        assertThat(path(SETTLED, CAPTURED)).isEmpty();
        assertThat(path(CAPTURED, INITIATED)).isEmpty();
        assertThat(path(CANCELLED, AUTHORIZED)).isEmpty();
        assertThat(path(SETTLED, SETTLED)).isEmpty();
    }

    @Test
    void minorUnitsFollowTheCurrencyExponent() {
        assertThat(MinorUnits.toDecimal(15075, "SAR")).isEqualByComparingTo("150.75");
        assertThat(MinorUnits.toDecimal(125000, "kwd")).isEqualByComparingTo("125.000");
        assertThat(MinorUnits.toDecimal(500, "JPY")).isEqualByComparingTo("500");
        assertThat(MinorUnits.toMinor(new BigDecimal("10.5"), "BHD")).isEqualTo(10500);
        assertThat(MinorUnits.toMinor(new BigDecimal("99.99"), "USD")).isEqualTo(9999);
    }
}
