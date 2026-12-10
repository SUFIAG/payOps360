package com.payops.payout.domain;

/**
 * Validated, normalised beneficiary details as entered for a payout or a beneficiary record:
 * IBAN in electronic form, upper-case ISO country and currency codes, trimmed optional fields.
 */
public record PayoutDetails(String name, String iban, String country, String currency, String email,
                            String reference) {
}
