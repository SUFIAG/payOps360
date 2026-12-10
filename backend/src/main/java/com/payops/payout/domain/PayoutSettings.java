package com.payops.payout.domain;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Per-organisation payout settings: the debtor (paying) account written into pain.001 and the
 * per-currency batch totals above which a second approver is required.
 */
public record PayoutSettings(long organizationId, String debtorName, String debtorIban, String debtorBic,
                             Map<String, BigDecimal> approvalThresholds) {

    public PayoutSettings {
        approvalThresholds = approvalThresholds == null ? Map.of() : Map.copyOf(approvalThresholds);
    }

    public static PayoutSettings defaults(long organizationId) {
        return new PayoutSettings(organizationId, null, null, null, Map.of());
    }
}
