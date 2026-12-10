package com.payops.payout.domain;

import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;

import java.time.Instant;

/**
 * Someone a tenant pays out to. The IBAN is stored in electronic form; for Saudi IBANs the bank
 * code and name are derived from it. Changing the name or country re-screens the beneficiary.
 */
public record Beneficiary(Long id, long organizationId, String name, String iban, String country, String currency,
                          String bankCode, String bankName, String email, String reference,
                          BeneficiaryScreeningStatus screeningStatus, String screeningDetail, Instant screenedAt,
                          String reviewedByEmail, Instant reviewedAt, String reviewNote, boolean active,
                          Long createdBy, Instant createdAt, Instant updatedAt, long version) {

    /** A new beneficiary, not yet screened ({@link #screened} sets the outcome). */
    public static Beneficiary create(long organizationId, PayoutDetails details, Long createdBy, Instant now) {
        Iban iban = Iban.parse(details.iban());
        return new Beneficiary(null, organizationId, details.name(), iban.value(), details.country(),
                details.currency(), iban.bankCode(), iban.bankName(), details.email(), details.reference(),
                BeneficiaryScreeningStatus.NOT_SCREENED, null, null, null, null, null, true, createdBy, now, now, 0);
    }

    /** Applies edited details; the IBAN of an existing beneficiary cannot change (create a new one). */
    public Beneficiary edit(PayoutDetails details, Instant now) {
        requireActive();
        if (!Iban.normalize(details.iban()).equals(iban)) {
            throw new DomainException("BENEFICIARY_IBAN_IMMUTABLE",
                    "The IBAN of a beneficiary cannot change; add a new beneficiary instead");
        }
        return new Beneficiary(id, organizationId, details.name(), iban, details.country(), details.currency(),
                bankCode, bankName, details.email(), details.reference(), screeningStatus, screeningDetail,
                screenedAt, reviewedByEmail, reviewedAt, reviewNote, true, createdBy, createdAt, now, version);
    }

    /** True when an edit changes what screening looks at, so the result must be refreshed. */
    public boolean needsRescreen(PayoutDetails details) {
        return !name.equalsIgnoreCase(details.name()) || !country.equals(details.country());
    }

    public Beneficiary screened(BeneficiaryScreeningStatus status, String detail, Instant now) {
        return new Beneficiary(id, organizationId, name, iban, country, currency, bankCode, bankName, email,
                reference, status, detail, now, null, null, null, active, createdBy, createdAt, now, version);
    }

    /** A compliance decision on a potential match: clear it (false positive) or block the beneficiary. */
    public Beneficiary review(boolean confirmedMatch, String reviewerEmail, String note, Instant now) {
        if (screeningStatus != BeneficiaryScreeningStatus.PENDING_REVIEW) {
            throw new ConflictException("BENEFICIARY_NOT_PENDING_REVIEW",
                    "Beneficiary " + id + " has no open screening match (" + screeningStatus + ")");
        }
        if (note == null || note.isBlank()) {
            throw new DomainException("NOTE_REQUIRED", "A review note is required");
        }
        BeneficiaryScreeningStatus next = confirmedMatch ? BeneficiaryScreeningStatus.BLOCKED
                : BeneficiaryScreeningStatus.CLEARED;
        return new Beneficiary(id, organizationId, name, iban, country, currency, bankCode, bankName, email,
                reference, next, screeningDetail, screenedAt, reviewerEmail, now, note.trim(), active, createdBy,
                createdAt, now, version);
    }

    public Beneficiary archive(Instant now) {
        requireActive();
        return new Beneficiary(id, organizationId, name, iban, country, currency, bankCode, bankName, email,
                reference, screeningStatus, screeningDetail, screenedAt, reviewedByEmail, reviewedAt, reviewNote,
                false, createdBy, createdAt, now, version);
    }

    public boolean blocksPayout() {
        return screeningStatus.blocksPayout();
    }

    private void requireActive() {
        if (!active) {
            throw new ConflictException("BENEFICIARY_ARCHIVED", "Beneficiary " + id + " is archived");
        }
    }
}
