package com.payops.iso20022.domain;

import com.payops.payment.domain.PaymentStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class TransactionStatusTest {

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "INITIATED,PDNG,-,-",
            "RETRY_PENDING,PDNG,-,-",
            "RETRY_IN_PROGRESS,PDNG,-,-",
            "AUTHORIZED,ACTC,-,-",
            "CAPTURED,ACSP,-,-",
            "PROCESSING,ACSP,-,-",
            "SETTLED,ACSC,-,-",
            "FAILED,RJCT,DO_NOT_HONOR,-",
            "RETRY_FAILED,RJCT,DO_NOT_HONOR,-",
            "CANCELLED,CANC,-,-",
            "REFUNDED,ACSC,-,REFUNDED",
            "CHARGEBACK,ACSC,-,CHARGEBACK"})
    void mapsEveryLifecycleStatus(PaymentStatus status, String code, String reason, String info) {
        TransactionStatus mapped = TransactionStatus.of(status, "DO_NOT_HONOR");
        assertThat(mapped.code()).isEqualTo(code);
        assertThat(mapped.reason()).isEqualTo(reason);
        assertThat(mapped.additionalInfo()).isEqualTo(info);
    }

    @ParameterizedTest
    @EnumSource(PaymentStatus.class)
    void everyStatusHasAMapping(PaymentStatus status) {
        assertThat(TransactionStatus.of(status, null).code()).isNotBlank();
    }

    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class, names = {"FAILED", "RETRY_FAILED"})
    void rejectionWithoutFailureCodeStillCarriesAReason(PaymentStatus status) {
        assertThat(TransactionStatus.of(status, null).reason()).isEqualTo("UNKNOWN");
    }
}
