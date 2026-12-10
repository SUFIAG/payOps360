package com.payops.ledger.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Totals per account and currency up to {@code asOf}. {@code balance} is signed by the account's
 * normal side: positive means a normal balance (debit for assets and expenses, credit otherwise).
 * {@code balanced} is true when total debits equal total credits in every currency.
 */
public record TrialBalance(Instant asOf, List<Row> rows, Map<String, Totals> totals, boolean balanced) {

    public record Row(String accountCode, String accountName, AccountType type, String currency, BigDecimal debit,
                      BigDecimal credit, BigDecimal balance) {
    }

    public record Totals(BigDecimal debit, BigDecimal credit) {
    }
}
