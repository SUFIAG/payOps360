package com.payops.payout.domain;

import java.math.BigDecimal;
import java.util.Map;

/** When a batch needs a second approver: any currency total above that currency's threshold. */
public final class ApprovalPolicy {

    private ApprovalPolicy() {
    }

    public static boolean requiresSecondApproval(Map<String, BigDecimal> totals, Map<String, BigDecimal> thresholds) {
        if (thresholds == null || thresholds.isEmpty()) {
            return false;
        }
        return totals.entrySet().stream().anyMatch(e -> {
            BigDecimal threshold = thresholds.get(e.getKey());
            return threshold != null && e.getValue().compareTo(threshold) > 0;
        });
    }
}
