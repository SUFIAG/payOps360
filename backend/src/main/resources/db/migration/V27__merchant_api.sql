-- Merchant-facing API.
--
-- 1. api_keys: server-to-server keys for a tenant's own systems. Only the SHA-256 hash is stored;
--    the raw key is shown once. A key acts as its creator, limited to its scopes, and stops working
--    when it is revoked or expires, or when the creator is disabled or loses a scoped permission.
-- 2. webhook_endpoints: HTTPS URLs that receive signed event notifications. The signing secret is
--    stored encrypted (AES-256-GCM, same key as the other connector secrets).
-- 3. merchant_events: every event offered to webhooks (the outbox), written in the same transaction
--    as the business change that caused it.
-- 4. webhook_deliveries: one row per (event, endpoint), retried with backoff until delivered or dead.

CREATE TABLE api_keys (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_id        UUID         NOT NULL UNIQUE,
    organization_id  BIGINT       NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    name             VARCHAR(80)  NOT NULL,
    key_prefix       VARCHAR(20)  NOT NULL,
    key_sha256       VARCHAR(64)  NOT NULL UNIQUE,
    scopes           TEXT[]       NOT NULL,
    created_by       BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at       TIMESTAMPTZ  NOT NULL,
    expires_at       TIMESTAMPTZ,
    last_used_at     TIMESTAMPTZ,
    revoked_at       TIMESTAMPTZ
);
CREATE INDEX ix_api_keys_org ON api_keys (organization_id, created_at DESC);

CREATE TABLE webhook_endpoints (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_id         UUID          NOT NULL UNIQUE,
    organization_id   BIGINT        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    url               VARCHAR(500)  NOT NULL,
    description       VARCHAR(200),
    event_types       TEXT[]        NOT NULL,
    secret_encrypted  TEXT          NOT NULL,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at        TIMESTAMPTZ   NOT NULL,
    updated_at        TIMESTAMPTZ   NOT NULL
);
CREATE INDEX ix_webhook_endpoints_org ON webhook_endpoints (organization_id);

CREATE TABLE merchant_events (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_id          UUID          NOT NULL UNIQUE,
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    event_type         VARCHAR(60)   NOT NULL,
    subject_reference  VARCHAR(80)   NOT NULL,
    payload            JSONB         NOT NULL,
    created_at         TIMESTAMPTZ   NOT NULL
);
CREATE INDEX ix_merchant_events_org ON merchant_events (organization_id, created_at DESC);
CREATE INDEX ix_merchant_events_created ON merchant_events (created_at);

CREATE TABLE webhook_deliveries (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_id         UUID          NOT NULL UNIQUE,
    organization_id   BIGINT        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    event_id          BIGINT        NOT NULL REFERENCES merchant_events (id) ON DELETE CASCADE,
    endpoint_id       BIGINT        NOT NULL REFERENCES webhook_endpoints (id) ON DELETE CASCADE,
    status            VARCHAR(10)   NOT NULL CHECK (status IN ('PENDING', 'DELIVERED', 'DEAD')),
    attempts          INT           NOT NULL DEFAULT 0,
    next_attempt_at   TIMESTAMPTZ   NOT NULL,
    last_status_code  INT,
    last_error        VARCHAR(500),
    created_at        TIMESTAMPTZ   NOT NULL,
    delivered_at      TIMESTAMPTZ,
    CONSTRAINT ux_webhook_deliveries_event_endpoint UNIQUE (event_id, endpoint_id)
);
CREATE INDEX ix_webhook_deliveries_due ON webhook_deliveries (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX ix_webhook_deliveries_endpoint ON webhook_deliveries (endpoint_id, created_at DESC);

ALTER TABLE api_keys ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON api_keys USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE webhook_endpoints ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON webhook_endpoints USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE merchant_events ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON merchant_events USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE webhook_deliveries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON webhook_deliveries USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
