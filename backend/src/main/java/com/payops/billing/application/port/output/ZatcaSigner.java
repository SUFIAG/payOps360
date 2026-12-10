package com.payops.billing.application.port.output;

import com.payops.billing.domain.ZatcaEnvironment;
import com.payops.billing.domain.ZatcaInvoice;

import java.time.Instant;

/** Keys, CSR and the cryptographic stamp of UBL 2.1 invoices (secp256k1, SHA-256, XAdES). */
public interface ZatcaSigner {

    /**
     * @param commonName      CN of the EGS unit
     * @param egsSerial       {@code 1-<solution>|2-<version>|3-<unit id>}
     * @param invoiceTypes    four flags: standard, simplified, (reserved), (reserved), for example 1100
     * @param location        registered address (city or short national address)
     * @param industry        business category
     */
    record CsrProfile(ZatcaEnvironment environment, String commonName, String egsSerial, String organizationName,
                      String organizationUnit, String vatNumber, String invoiceTypes, String location,
                      String industry) {
    }

    /** @param privateKey PKCS#8, base64; @param csr base64 of the PEM text, as FATOORA expects */
    record KeyAndCsr(String privateKey, String csr) {
    }

    /** @param invoiceHash base64 SHA-256 of the canonical invoice; @param xml the signed document */
    record Signed(String xml, String invoiceHash, String qrTlv) {
    }

    KeyAndCsr newKey(CsrProfile profile);

    /** @param certificate base64 DER of the CSID certificate */
    Signed sign(ZatcaInvoice invoice, String privateKey, String certificate);

    /** Expiry of a base64 DER certificate. */
    Instant certificateExpiry(String certificate);
}
