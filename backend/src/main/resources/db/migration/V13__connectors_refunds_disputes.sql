-- Provider connectors, refunds and disputes (roadmap Phase 4).
--
-- 1. provider_connections: one Stripe or Checkout.com connection per provider of a tenant.
--    Webhooks arrive at /api/v1/webhooks/{connector}/{endpoint_id}; endpoint_id is public and
--    random, the webhook signing secret and the optional API key are AES-GCM encrypted.
-- 2. connector_payment_links: which PayOps360 payment a provider payment id belongs to.
-- 3. inbound_webhook_events: deduplication and an operator log of received events. The raw
--    payload is never stored (it can carry card holder and personal data); only its SHA-256.
-- 4. refunds (maker-checker) and disputes.

-- --------------------------------------------------------------- provider connections
CREATE TABLE provider_connections (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id     BIGINT        NOT NULL REFERENCES organizations (id),
    provider_id         BIGINT        NOT NULL REFERENCES providers (id),
    connector_type      VARCHAR(20)   NOT NULL CHECK (connector_type IN ('STRIPE', 'CHECKOUT')),
    endpoint_id         UUID          NOT NULL UNIQUE,
    webhook_secret_enc  VARCHAR(1024) NOT NULL,
    api_key_enc         VARCHAR(1024),
    environment         VARCHAR(10)   NOT NULL DEFAULT 'SANDBOX' CHECK (environment IN ('SANDBOX', 'LIVE')),
    settle_on_capture   BOOLEAN       NOT NULL DEFAULT TRUE,
    active              BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ux_provider_connection UNIQUE (organization_id, provider_id)
);

CREATE TABLE connector_payment_links (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id      BIGINT        NOT NULL REFERENCES organizations (id),
    connection_id        BIGINT        NOT NULL REFERENCES provider_connections (id),
    external_payment_id  VARCHAR(255)  NOT NULL,
    payment_reference    VARCHAR(40)   NOT NULL,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ux_connector_payment_link UNIQUE (connection_id, external_payment_id)
);
CREATE INDEX ix_connector_links_payment ON connector_payment_links (organization_id, payment_reference);

CREATE TABLE inbound_webhook_events (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id),
    connection_id      BIGINT        NOT NULL REFERENCES provider_connections (id),
    external_event_id  VARCHAR(255)  NOT NULL,
    event_type         VARCHAR(100)  NOT NULL,
    payload_sha256     CHAR(64)      NOT NULL,
    status             VARCHAR(12)   NOT NULL CHECK (status IN ('PROCESSED', 'IGNORED', 'FAILED', 'DUPLICATE')),
    detail             VARCHAR(500),
    received_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ux_inbound_webhook_event UNIQUE (connection_id, external_event_id)
);
CREATE INDEX ix_inbound_webhook_events_conn ON inbound_webhook_events (connection_id, received_at DESC);

-- --------------------------------------------------------------------------- refunds
CREATE TABLE refunds (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id     BIGINT         NOT NULL REFERENCES organizations (id),
    payment_reference   VARCHAR(40)    NOT NULL,
    amount              NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
    currency            VARCHAR(3)     NOT NULL,
    reason              VARCHAR(500),
    status              VARCHAR(12)    NOT NULL CHECK (status IN ('REQUESTED', 'APPROVED', 'SUBMITTED', 'SUCCEEDED',
                                                                   'FAILED', 'REJECTED')),
    requested_by        BIGINT,
    requested_by_email  VARCHAR(320)   NOT NULL,
    approved_by         BIGINT,
    approved_by_email   VARCHAR(320),
    decided_at          TIMESTAMPTZ,
    external_refund_id  VARCHAR(255),
    failure_reason      VARCHAR(500),
    processing_note     VARCHAR(500),
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    version             BIGINT         NOT NULL DEFAULT 0
);
CREATE INDEX ix_refunds_payment ON refunds (organization_id, payment_reference);
CREATE INDEX ix_refunds_status ON refunds (organization_id, status, created_at DESC);
CREATE UNIQUE INDEX ux_refunds_external ON refunds (organization_id, external_refund_id)
    WHERE external_refund_id IS NOT NULL;

-- -------------------------------------------------------------------------- disputes
CREATE TABLE disputes (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id      BIGINT         NOT NULL REFERENCES organizations (id),
    payment_reference    VARCHAR(40)    NOT NULL,
    external_dispute_id  VARCHAR(255),
    reason_code          VARCHAR(100)   NOT NULL,
    amount               NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
    currency             VARCHAR(3)     NOT NULL,
    status               VARCHAR(20)    NOT NULL CHECK (status IN ('OPEN', 'EVIDENCE_SUBMITTED', 'WON', 'LOST',
                                                                    'ACCEPTED')),
    due_by               TIMESTAMPTZ,
    evidence_note        TEXT           CHECK (evidence_note IS NULL OR length(evidence_note) <= 4000),
    opened_by            VARCHAR(40)    NOT NULL,
    resolution_note      VARCHAR(500),
    resolved_at          TIMESTAMPTZ,
    created_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),
    version              BIGINT         NOT NULL DEFAULT 0
);
CREATE INDEX ix_disputes_status ON disputes (organization_id, status, created_at DESC);
CREATE INDEX ix_disputes_payment ON disputes (organization_id, payment_reference);
CREATE UNIQUE INDEX ux_disputes_external ON disputes (organization_id, external_dispute_id)
    WHERE external_dispute_id IS NOT NULL;

-- ------------------------------------------------------------------- access control
-- The webhook log is append-only apart from the status written by the same transaction.
REVOKE DELETE, TRUNCATE ON inbound_webhook_events FROM payops_app;
REVOKE DELETE, TRUNCATE ON refunds FROM payops_app;
REVOKE DELETE, TRUNCATE ON disputes FROM payops_app;

ALTER TABLE provider_connections ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON provider_connections USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE connector_payment_links ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON connector_payment_links USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE inbound_webhook_events ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inbound_webhook_events USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE refunds ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON refunds USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE disputes ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON disputes USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
