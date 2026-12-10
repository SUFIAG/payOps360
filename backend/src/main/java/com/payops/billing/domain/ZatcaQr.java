package com.payops.billing.domain;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

/**
 * ZATCA e-invoicing phase 1 (generation) QR payload: TLV fields 1 seller name, 2 seller VAT number,
 * 3 invoice timestamp, 4 total with VAT, 5 VAT total; base64 encoded. Phase 2 (integration with
 * the FATOORA platform) adds tags 6 to 9: see {@link #phase2}.
 */
public final class ZatcaQr {

    private ZatcaQr() {
    }

    public static String encode(String sellerName, String sellerVat, Instant issuedAt, long totalMinor, long vatMinor) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tag(out, 1, sellerName);
        tag(out, 2, sellerVat);
        tag(out, 3, issuedAt.truncatedTo(ChronoUnit.SECONDS).toString());
        tag(out, 4, BigDecimal.valueOf(totalMinor, 2).toPlainString());
        tag(out, 5, BigDecimal.valueOf(vatMinor, 2).toPlainString());
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    /**
     * Phase 2 QR: tags 1-5 as in phase 1 (timestamp in Riyadh local time without zone), 6 invoice hash
     * (base64 text), 7 ECDSA signature (base64 text), 8 the public key (DER), and for simplified invoices
     * 9 the signature of the certificate by ZATCA's CA.
     */
    public static String phase2(String sellerName, String sellerVat, String timestamp, String total, String vat,
                                String invoiceHash, String signature, byte[] publicKey, byte[] certificateSignature) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tag(out, 1, sellerName);
        tag(out, 2, sellerVat);
        tag(out, 3, timestamp);
        tag(out, 4, total);
        tag(out, 5, vat);
        tag(out, 6, invoiceHash);
        tag(out, 7, signature);
        tag(out, 8, publicKey);
        if (certificateSignature != null) {
            tag(out, 9, certificateSignature);
        }
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static void tag(ByteArrayOutputStream out, int tag, String value) {
        tag(out, tag, (value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
    }

    private static void tag(ByteArrayOutputStream out, int tag, byte[] bytes) {
        if (bytes.length > 255) {
            throw new IllegalArgumentException("TLV value too long for tag " + tag);
        }
        out.write(tag);
        out.write(bytes.length);
        out.writeBytes(bytes);
    }
}
