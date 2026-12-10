package com.payops.payment.application;

import com.payops.payment.application.port.input.PaymentCommandUseCase.IngestCommand;
import com.payops.payment.domain.PaymentMethod;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class IngestFingerprintTest {

    @Test
    void sameRequestGivesSameFingerprintAndAmountScaleIsIgnored() {
        assertThat(command("10.5", "CUS-1").fingerprint())
                .isEqualTo(command("10.50", "CUS-1").fingerprint())
                .hasSize(64);
    }

    @Test
    void differentRequestGivesDifferentFingerprint() {
        assertThat(command("10.50", "CUS-1").fingerprint()).isNotEqualTo(command("10.51", "CUS-1").fingerprint());
        assertThat(command("10.50", "CUS-1").fingerprint()).isNotEqualTo(command("10.50", "CUS-2").fingerprint());
    }

    private static IngestCommand command(String amount, String customer) {
        return new IngestCommand("idem-1", "ORD-1", new BigDecimal(amount), "usd", "stripe", customer,
                PaymentMethod.CARD, "4242", "sa", null, null, null, null);
    }
}
