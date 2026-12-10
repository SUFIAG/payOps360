package com.payops.ledger.domain;

import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Pattern;

/** One side of a journal entry: a positive debit or a positive credit to one account, in one currency. */
public record JournalLine(String accountCode, String currency, BigDecimal debit, BigDecimal credit) {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    public static final int MAX_SCALE = 4;

    public JournalLine {
        if (accountCode == null || accountCode.isBlank()) {
            throw new DomainException("LEDGER_INVALID_LINE", "Each line needs an account");
        }
        currency = currency == null ? null : currency.trim().toUpperCase(Locale.ROOT);
        if (currency == null || !CURRENCY.matcher(currency).matches()) {
            throw new DomainException("LEDGER_INVALID_LINE", "Each line needs a 3-letter currency code");
        }
        debit = debit == null ? BigDecimal.ZERO : debit;
        credit = credit == null ? BigDecimal.ZERO : credit;
        boolean oneSide = (debit.signum() > 0 && credit.signum() == 0) || (credit.signum() > 0 && debit.signum() == 0);
        if (!oneSide) {
            throw new DomainException("LEDGER_INVALID_LINE",
                    "Each line must have either a positive debit or a positive credit, not both");
        }
        if (debit.stripTrailingZeros().scale() > MAX_SCALE || credit.stripTrailingZeros().scale() > MAX_SCALE) {
            throw new DomainException("LEDGER_INVALID_LINE", "Amounts may have at most " + MAX_SCALE + " decimals");
        }
    }

    public static JournalLine debit(String accountCode, String currency, BigDecimal amount) {
        return new JournalLine(accountCode, currency, amount, BigDecimal.ZERO);
    }

    public static JournalLine credit(String accountCode, String currency, BigDecimal amount) {
        return new JournalLine(accountCode, currency, BigDecimal.ZERO, amount);
    }

    /** The same amount on the other side: used by reversing entries. */
    public JournalLine opposite() {
        return new JournalLine(accountCode, currency, credit, debit);
    }
}
