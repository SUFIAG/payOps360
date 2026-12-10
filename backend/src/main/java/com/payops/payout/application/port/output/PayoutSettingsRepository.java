package com.payops.payout.application.port.output;

import com.payops.payout.domain.PayoutSettings;

import java.util.Optional;

public interface PayoutSettingsRepository {

    Optional<PayoutSettings> find(long organizationId);

    PayoutSettings save(PayoutSettings settings);
}
