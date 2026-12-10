package com.payops.ledger.domain;

/**
 * Accounts every organisation gets, used by the automatic postings.
 * <ul>
 *     <li>PROVIDER_CLEARING: money a provider owes the merchant. Captures add to it; settlements,
 *         refunds and chargebacks take from it. Its balance is the amount not yet settled, net of
 *         refunds and chargebacks the provider will deduct.</li>
 *     <li>BANK: the merchant's settlement bank account. Settlements add to it, payouts take from it.</li>
 *     <li>REFUNDS is a contra-income account, so its balance shows as negative income.</li>
 * </ul>
 */
public enum SystemAccount {
    BANK("1000", "Settlement bank account", AccountType.ASSET),
    PROVIDER_CLEARING("1100", "Provider clearing (due from providers)", AccountType.ASSET),
    SALES("4000", "Captured payments", AccountType.INCOME),
    REFUNDS("4100", "Refunds (contra income)", AccountType.INCOME),
    CHARGEBACKS("5000", "Chargeback losses", AccountType.EXPENSE),
    DISBURSEMENTS("5100", "Payouts to beneficiaries", AccountType.EXPENSE);

    private final String code;
    private final String accountName;
    private final AccountType type;

    SystemAccount(String code, String accountName, AccountType type) {
        this.code = code;
        this.accountName = accountName;
        this.type = type;
    }

    public String code() {
        return code;
    }

    public String accountName() {
        return accountName;
    }

    public AccountType type() {
        return type;
    }
}
