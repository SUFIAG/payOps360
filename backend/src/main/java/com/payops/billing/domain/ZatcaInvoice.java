package com.payops.billing.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Everything the UBL 2.1 document of one invoice needs. Amounts are minor units (halalas).
 *
 * @param typeCode         388 invoice, 381 credit note, 383 debit note
 * @param billingReference number of the original invoice (credit and debit notes)
 * @param reason           reason for issuing a credit or debit note (KSA-10)
 */
public record ZatcaInvoice(String number, UUID uuid, int typeCode, Invoice.Type invoiceType, Instant issuedAt,
                           LocalDate supplyDate, String currency, List<Line> lines, long subtotalMinor,
                           long vatMinor, long totalMinor, Invoice.Party seller, SellerAddress sellerAddress,
                           Invoice.Party buyer, String billingReference, String reason, long icv,
                           String previousHash) {

    public static final int INVOICE = 388;
    public static final int CREDIT_NOTE = 381;
    public static final int DEBIT_NOTE = 383;

    /** VAT rate, percent, of every line (standard rated). */
    public static final String VAT_PERCENT = "15.00";

    public record Line(String name, long quantity, long unitPriceMinor, long amountMinor, long vatMinor) {
    }

    /** Parts of the Saudi national address that the plain invoice party does not carry. */
    public record SellerAddress(String street, String buildingNumber, String district) {
    }

    public ZatcaInvoice {
        lines = List.copyOf(lines);
    }

    /**
     * Lines with their VAT, each rounded on its own (BR-KSA-50: line VAT is the line net amount times
     * the rate). The document VAT is computed on the subtotal, as ZATCA's BR-S-09 requires.
     */
    public static List<Line> lines(List<Statement.Line> source) {
        return source.stream().map(l -> new Line(lineName(l.code()), l.quantity(), l.unitPriceMinor(), l.amountMinor(),
                java.math.BigDecimal.valueOf(l.amountMinor()).multiply(Statement.VAT_RATE)
                        .setScale(0, java.math.RoundingMode.HALF_UP).longValueExact())).toList();
    }

    private static String lineName(String code) {
        return switch (code) {
            case "PLAN_FEE" -> "PayOps360 subscription - monthly plan fee";
            case "PAYMENT_OVERAGE_PER_1000" -> "PayOps360 payments above plan allowance (per 1,000)";
            default -> code;
        };
    }
}
