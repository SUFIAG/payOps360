package com.payops.notification.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Events a webhook endpoint can subscribe to. {@link #wireName()} is the {@code type} field of the payload. */
public enum MerchantEventType {
    PAYMENT_CREATED("payment.created"),
    PAYMENT_UPDATED("payment.updated"),
    REFUND_UPDATED("refund.updated"),
    DISPUTE_UPDATED("dispute.updated"),
    PAYOUT_BATCH_UPDATED("payout_batch.updated"),
    PAYOUT_ITEM_UPDATED("payout_item.updated"),
    KYC_PROFILE_UPDATED("kyc_profile.updated");

    /** Sent only by the "send test event" action. */
    public static final String TEST_EVENT = "webhook.test";

    private final String wireName;

    MerchantEventType(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static Optional<MerchantEventType> fromWire(String value) {
        return Arrays.stream(values()).filter(t -> t.wireName.equals(value)).findFirst();
    }

    public static List<String> wireNames() {
        return Arrays.stream(values()).map(MerchantEventType::wireName).toList();
    }
}
