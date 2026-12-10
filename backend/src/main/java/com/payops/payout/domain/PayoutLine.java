package com.payops.payout.domain;

/**
 * One payout as entered (JSON item or CSV row), before validation. All values are raw text.
 *
 * @param row           1-based row number used in error reports (the CSV file line, or the item index)
 * @param beneficiaryId an existing beneficiary to pay; when set, the other beneficiary fields are ignored
 */
public record PayoutLine(int row, Long beneficiaryId, String name, String iban, String country, String currency,
                         String amount, String email, String reference) {

    public PayoutLine withBeneficiary(Beneficiary b) {
        return new PayoutLine(row, b.id(), b.name(), b.iban(), b.country(),
                currency == null || currency.isBlank() ? b.currency() : currency, amount, b.email(),
                reference == null || reference.isBlank() ? b.reference() : reference);
    }
}
