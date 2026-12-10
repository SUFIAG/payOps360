package com.payops.audit.application.port.output;

import com.payops.audit.domain.AuditAnchor;

import java.util.Optional;

/**
 * Write-once storage for audit chain anchors (in AWS: an S3 bucket with Object Lock in
 * compliance mode, so no one, including the account root, can delete or overwrite an anchor
 * before its retention ends).
 */
public interface AuditAnchorStore {

    /** False when no store is configured (local development); anchoring is then skipped. */
    boolean enabled();

    void publish(AuditAnchor anchor);

    /** The anchor with the highest entry id for the tenant, if any. */
    Optional<AuditAnchor> latest(long organizationId);
}
