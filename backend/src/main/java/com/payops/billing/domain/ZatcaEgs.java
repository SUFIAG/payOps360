package com.payops.billing.domain;

import java.time.Instant;

/**
 * The platform's e-invoice generation solution (EGS) unit. Secrets are ciphertext. {@code icv} is
 * the counter of the last signed document and {@code lastInvoiceHash} its hash (the next PIH).
 */
public record ZatcaEgs(ZatcaEnvironment environment, Status status, String egsSerial, String privateKeyEncrypted,
                       String csr, String complianceRequestId, String complianceTokenEncrypted,
                       String complianceSecretEncrypted, String productionTokenEncrypted,
                       String productionSecretEncrypted, String certificate, Instant certificateExpiresAt, long icv,
                       String lastInvoiceHash, Instant activatedAt, String detail) {

    /** PIH of the first document: base64 of the hex SHA-256 of "0", as ZATCA specifies. */
    public static final String INITIAL_HASH =
            "NWZlY2ViNjZmZmM4NmYzOGQ5NTI3ODZjNmQ2OTZjNzljMmRiYzIzOWRkNGU5MWI0NjcyOWQ3M2EyN2ZiNTdlOQ==";

    public enum Status { ONBOARDING, ACTIVE, FAILED }

    public boolean active() {
        return status == Status.ACTIVE && certificate != null && productionTokenEncrypted != null;
    }
}
