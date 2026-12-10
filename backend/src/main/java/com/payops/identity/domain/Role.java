package com.payops.identity.domain;

import java.util.EnumSet;
import java.util.Set;

import static com.payops.identity.domain.Permission.*;

/**
 * Least-privilege role catalogue. Segregation of duties: only ADMIN manages
 * users, AUDITOR has read-only access plus the audit trail.
 */
public enum Role {
    ADMIN(EnumSet.allOf(Permission.class)),
    OPERATIONS_MANAGER(EnumSet.of(PAYMENT_READ, PAYMENT_WRITE, PROVIDER_READ, PROVIDER_MANAGE, ALERT_READ,
            ALERT_MANAGE, INCIDENT_READ, INCIDENT_MANAGE, ANALYTICS_READ, AI_USE, AUDIT_READ, NOTIFICATION_MANAGE,
            RECON_READ, RECON_MANAGE, REFUND_REQUEST, REFUND_APPROVE, DISPUTE_MANAGE, CONNECTOR_MANAGE,
            SCREENING_REVIEW, PAYOUT_REQUEST, PAYOUT_APPROVE, SCHEDULE_MANAGE, ROUTING_MANAGE, FRAUD_MANAGE,
            FRAUD_REVIEW, AML_REVIEW, OPS_MANAGE, LEDGER_READ, LEDGER_MANAGE,
            KYC_MANAGE, KYC_REVIEW)),
    ANALYST(EnumSet.of(PAYMENT_READ, PROVIDER_READ, ALERT_READ, INCIDENT_READ, ANALYTICS_READ, AI_USE, RECON_READ, LEDGER_READ)),
    SUPPORT(EnumSet.of(PAYMENT_READ, PROVIDER_READ, ALERT_READ, ALERT_MANAGE, INCIDENT_READ, AI_USE, REFUND_REQUEST, FRAUD_REVIEW, KYC_MANAGE)),
    AUDITOR(EnumSet.of(PAYMENT_READ, PROVIDER_READ, ALERT_READ, INCIDENT_READ, ANALYTICS_READ, AUDIT_READ, RECON_READ, LEDGER_READ));

    private final Set<Permission> permissions;

    Role(Set<Permission> permissions) {
        this.permissions = permissions;
    }

    public Set<Permission> permissions() {
        return EnumSet.copyOf(permissions);
    }
}
