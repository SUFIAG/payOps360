package com.payops.ledger.domain;

/** Account classes. Assets and expenses grow on the debit side; the others on the credit side. */
public enum AccountType {
    ASSET,
    LIABILITY,
    EQUITY,
    INCOME,
    EXPENSE;

    public boolean debitNormal() {
        return this == ASSET || this == EXPENSE;
    }
}
