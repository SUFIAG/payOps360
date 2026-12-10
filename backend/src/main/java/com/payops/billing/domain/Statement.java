package com.payops.billing.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/**
 * A monthly usage statement: plan fee, payment overage and VAT. Amounts are minor units.
 */
public record Statement(YearMonth period, String planCode, String currency, Usage usage, List<Line> lines,
                        long subtotalMinor, long vatMinor, long totalMinor, boolean frozen) {

    /** Saudi VAT (15 %), applied to every line. */
    public static final BigDecimal VAT_RATE = new BigDecimal("0.15");

    public record Line(String code, long quantity, long unitPriceMinor, long amountMinor) {
    }

    public static Statement compute(YearMonth period, Plan plan, Usage usage) {
        List<Line> lines = new ArrayList<>();
        lines.add(new Line("PLAN_FEE", 1, plan.monthlyPriceMinor(), plan.monthlyPriceMinor()));
        Long included = plan.includedPayments();
        if (included != null && usage.payments() > included && plan.overagePer1000Minor() > 0) {
            long blocks = (usage.payments() - included + 999) / 1000;
            lines.add(new Line("PAYMENT_OVERAGE_PER_1000", blocks, plan.overagePer1000Minor(),
                    blocks * plan.overagePer1000Minor()));
        }
        long subtotal = lines.stream().mapToLong(Line::amountMinor).sum();
        long vat = BigDecimal.valueOf(subtotal).multiply(VAT_RATE).setScale(0, RoundingMode.HALF_UP).longValueExact();
        return new Statement(period, plan.code(), plan.currency(), usage, List.copyOf(lines), subtotal, vat,
                subtotal + vat, false);
    }

    public Statement asFrozen() {
        return new Statement(period, planCode, currency, usage, lines, subtotalMinor, vatMinor, totalMinor, true);
    }
}
