package com.payops.audit.application.port.output;

/**
 * Computes and checks the seal of an audit entry. The production implementation is a
 * keyed HMAC: the key lives outside the database (AWS Secrets Manager, encrypted with a
 * KMS key), so database access alone is not enough to forge or rewrite the chain.
 */
public interface AuditSealer {

    /** Algorithm of every new seal. */
    String CURRENT_ALGORITHM = "HMAC-SHA256";
    /** Unkeyed hash of rows written before the HMAC migration; verified, never written. */
    String LEGACY_ALGORITHM = "SHA-256";

    record Seal(String algorithm, String keyId, String value) {
    }

    /** Seals {@code canonical} with the current key. */
    Seal seal(String canonical);

    /** True when {@code value} is the correct seal of {@code canonical} for that algorithm and key. */
    boolean verify(String canonical, String algorithm, String keyId, String value);
}
