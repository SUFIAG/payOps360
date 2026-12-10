package com.payops.kyc.application.port.input;

public interface KycMonitoringUseCase {

    /** VERIFIED profiles past their review date become EXPIRED. */
    int expireDue();

    /** Re-screens up to {@code limit} open or verified profiles not screened in the last day. */
    int rescreenStale(int limit);
}
