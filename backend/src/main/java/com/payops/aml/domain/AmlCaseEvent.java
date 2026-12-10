package com.payops.aml.domain;

import java.time.Instant;

/** One entry of a case timeline. {@code actorUserId} is null for the monitoring system. */
public record AmlCaseEvent(Long id, long organizationId, long caseId, Type type, AmlCaseStatus fromStatus,
                           AmlCaseStatus toStatus, String note, Long actorUserId, String actorEmail,
                           Instant createdAt) {

    public enum Type { CREATED, ALERT_ADDED, STATUS_CHANGED, ASSIGNED, NOTE, STR_FILED, STR_SUBMITTED }
}
