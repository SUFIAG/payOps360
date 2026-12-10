package com.payops.kyc.domain;

import java.time.Instant;

public record KycEvent(long id, String type, KycStatus fromStatus, KycStatus toStatus, String actor, String note,
                       Instant occurredAt) {
}
