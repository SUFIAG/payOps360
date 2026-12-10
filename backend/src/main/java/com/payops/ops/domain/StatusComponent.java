package com.payops.ops.domain;

/** Platform components shown on the public status page, in display order. */
public enum StatusComponent {
    /** The REST API and web console (request error rate). */
    API,
    /** PostgreSQL (RDS): reachability, query latency, connection-pool waits. */
    DATABASE,
    /** Redis (ElastiCache): shared rate limits and live-event fan-out. */
    REDIS,
    /** Background jobs and queues (reconciliation job queue). */
    BACKGROUND_JOBS,
    /** Outbound e-mail (the e-mail outbox). */
    OUTBOUND_EMAIL,
    /** Inbound provider webhooks (Stripe, Checkout.com). */
    PROVIDER_WEBHOOKS
}
