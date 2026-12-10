package com.payops.billing.domain;

/**
 * FATOORA platform environments. SANDBOX is the developer portal (no real taxpayer), SIMULATION
 * the pre-production copy of the live system, PRODUCTION the live system.
 */
public enum ZatcaEnvironment {
    SANDBOX("TSTZATCA-Code-Signing"),
    SIMULATION("PREZATCA-Code-Signing"),
    PRODUCTION("ZATCA-Code-Signing");

    private final String certificateTemplate;

    ZatcaEnvironment(String certificateTemplate) {
        this.certificateTemplate = certificateTemplate;
    }

    /** Value of the certificate template name extension the CSR must carry. */
    public String certificateTemplate() {
        return certificateTemplate;
    }
}
