package com.payops.identity.domain;

/**
 * Fine-grained capabilities. Endpoints authorize against permissions, never
 * against role names, so roles can evolve without touching controllers.
 */
public enum Permission {
    PAYMENT_READ,
    PAYMENT_WRITE,
    PROVIDER_READ,
    PROVIDER_MANAGE,
    ALERT_READ,
    ALERT_MANAGE,
    INCIDENT_READ,
    INCIDENT_MANAGE,
    ANALYTICS_READ,
    AI_USE,
    USER_MANAGE,
    AUDIT_READ,
    /** Configure notification channels, routing rules, escalation policies and SLA targets. */
    NOTIFICATION_MANAGE,
    /** View settlement batches, reconciliation exceptions, fee schedules and reconciliation KPIs. */
    RECON_READ,
    /** Import settlement files, work the exception queue, edit fee schedules and column mappings. */
    RECON_MANAGE,
    /** View the plan, usage and statements; change the plan. */
    BILLING_MANAGE,
    /** Request a refund on a settled payment (maker). */
    REFUND_REQUEST,
    /** Approve or reject a refund someone else requested (checker). */
    REFUND_APPROVE,
    DISPUTE_MANAGE,
    /** Manage provider connections: API keys, webhook endpoints and secrets. */
    CONNECTOR_MANAGE,
    /** Review sanctions-screening hits. */
    SCREENING_REVIEW,
    /** Configure single sign-on (OIDC) and SCIM provisioning. */
    SSO_MANAGE,
    /** Create payout batches and beneficiaries (maker). */
    PAYOUT_REQUEST,
    /** Approve or reject a payout batch someone else created (checker). */
    PAYOUT_APPROVE,
    /** Create, pause and cancel scheduled and recurring payments. */
    SCHEDULE_MANAGE,
    /** Configure smart-routing rules and provider failover. */
    ROUTING_MANAGE,
    /** Configure fraud rules and lists. */
    FRAUD_MANAGE,
    /** Work the fraud review queue (approve or decline held payments). */
    FRAUD_REVIEW,
    /** Work AML transaction-monitoring alerts and cases. */
    AML_REVIEW,
    /** Publish status-page updates and export compliance evidence. */
    OPS_MANAGE,
    /** View the chart of accounts, journal and trial balance. */
    LEDGER_READ,
    /** Add accounts, post and reverse manual journal entries, lock accounting periods. */
    LEDGER_MANAGE,
    /** Create and update customer KYC profiles and the KYC vendor webhook. */
    KYC_MANAGE,
    /** Verify or reject KYC profiles (enhanced due diligence sign-off). */
    KYC_REVIEW,
    /** Create and revoke API keys and manage outbound webhook endpoints. */
    DEVELOPER_MANAGE
}
