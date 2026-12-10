package com.payops.ops.domain;

import java.time.Instant;

/** One entry of a status item's public timeline. {@code bodyAr} is optional (falls back to English). */
public record StatusUpdate(Long id, StatusIncidentState state, String bodyEn, String bodyAr, Long createdBy,
                           Instant createdAt) {
}
