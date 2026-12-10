package com.payops.audit.domain;

/**
 * An audit entry as stored, with its chain link and seal.
 *
 * @param algorithm {@code HMAC-SHA256} (keyed, current) or {@code SHA-256} (rows written before V6)
 * @param keyId     identifier of the HMAC key, {@code null} for SHA-256 rows
 */
public record StoredAuditEntry(long id, AuditEntry entry, String previousHash, String entryHash,
                               String algorithm, String keyId) {
}
