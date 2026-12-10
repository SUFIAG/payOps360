package com.payops.billing.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The signed UBL document of one invoice or credit note and its clearance or reporting outcome. */
public record ZatcaDocument(long invoiceId, long organizationId, long icv, UUID uuid, String invoiceHash,
                            String previousHash, String signedXml, String qrTlv, Status status, String clearedXml,
                            List<String> warnings, List<String> errors, int attempts, Instant nextAttemptAt,
                            Instant createdAt, Instant submittedAt) {

    /** Retries of a submission that failed for a transient reason (network, 5xx, 429). */
    public static final int MAX_ATTEMPTS = 12;

    public enum Status { PENDING, CLEARED, REPORTED, REJECTED }

    public ZatcaDocument {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    /** The document to hand to the buyer: the ZATCA-stamped one once cleared. */
    public String deliverableXml() {
        return clearedXml != null ? clearedXml : signedXml;
    }

    /** Backoff for the next attempt: 1, 2, 4 ... minutes, at most 6 hours. */
    public static java.time.Duration backoff(int attempts) {
        long minutes = Math.min(360, 1L << Math.min(attempts, 9));
        return java.time.Duration.ofMinutes(minutes);
    }
}
