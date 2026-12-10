package com.payops.audit.adapter.output.anchor;

import com.payops.audit.application.port.output.AuditAnchorStore;
import com.payops.audit.domain.AuditAnchor;

import java.util.Optional;

/** Used when {@code payops.audit.anchor.bucket} is empty (local development and tests). */
class DisabledAuditAnchorStore implements AuditAnchorStore {

    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public void publish(AuditAnchor anchor) {
        throw new IllegalStateException("No audit anchor store is configured");
    }

    @Override
    public Optional<AuditAnchor> latest(long organizationId) {
        return Optional.empty();
    }
}
