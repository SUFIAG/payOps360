package com.payops.refund.domain;

import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.time.Instant;

/** A chargeback dispute raised by the card holder's bank, tracked to its outcome. */
public record Dispute(Long id, long organizationId, String paymentReference, String externalDisputeId,
                      String reasonCode, BigDecimal amount, String currency, DisputeStatus status, Instant dueBy,
                      String evidenceNote, String openedBy, String resolutionNote, Instant resolvedAt,
                      Instant createdAt, Instant updatedAt, long version) {

    public static final int MAX_EVIDENCE_NOTE = 4000;

    public static Dispute open(long organizationId, String paymentReference, String externalDisputeId,
                               String reasonCode, BigDecimal amount, String currency, Instant dueBy,
                               String openedBy, Instant now) {
        return new Dispute(null, organizationId, paymentReference, externalDisputeId, reasonCode, amount, currency,
                DisputeStatus.OPEN, dueBy, null, openedBy, null, null, now, now, 0);
    }

    public Dispute submitEvidence(String note, Instant now) {
        requireOpen();
        if (note == null || note.isBlank() || note.length() > MAX_EVIDENCE_NOTE) {
            throw new DomainException("INVALID_EVIDENCE", "Evidence note must be 1 to " + MAX_EVIDENCE_NOTE + " characters");
        }
        return new Dispute(id, organizationId, paymentReference, externalDisputeId, reasonCode, amount, currency,
                DisputeStatus.EVIDENCE_SUBMITTED, dueBy, note, openedBy, resolutionNote, resolvedAt, createdAt, now,
                version);
    }

    public Dispute resolve(DisputeStatus outcome, Instant now) {
        requireOpen();
        if (outcome == null || outcome.isOpen()) {
            throw new DomainException("INVALID_OUTCOME", "Outcome must be WON, LOST or ACCEPTED");
        }
        return new Dispute(id, organizationId, paymentReference, externalDisputeId, reasonCode, amount, currency,
                outcome, dueBy, evidenceNote, openedBy, resolutionNote, now, createdAt, now, version);
    }

    public Dispute withResolutionNote(String note) {
        return new Dispute(id, organizationId, paymentReference, externalDisputeId, reasonCode, amount, currency,
                status, dueBy, evidenceNote, openedBy, note, resolvedAt, createdAt, updatedAt, version);
    }

    private void requireOpen() {
        if (!status.isOpen()) {
            throw new ConflictException("DISPUTE_CLOSED", "Dispute " + id + " is already " + status);
        }
    }
}
