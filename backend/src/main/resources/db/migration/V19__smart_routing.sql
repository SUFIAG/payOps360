-- Phase 5c: smart routing and failover across providers.

-- Routing rules, evaluated in ascending priority. At most one default rule per organisation:
-- it has no conditions and is used when no other enabled rule matches.
CREATE TABLE routing_rules (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id BIGINT       NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    name            VARCHAR(120) NOT NULL,
    priority        INT          NOT NULL,
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    is_default      BOOLEAN      NOT NULL DEFAULT FALSE,
    -- {"currencies":[],"methods":[],"countries":[],"minAmount":null,"maxAmount":null,"customerPrefix":null}
    conditions      JSONB        NOT NULL DEFAULT '{}'::jsonb,
    strategy        VARCHAR(30)  NOT NULL CHECK (strategy IN ('PRIORITY', 'LOWEST_COST', 'HIGHEST_SUCCESS_RATE', 'WEIGHTED')),
    -- [{"providerCode":"stripe","weight":70}, ...] in priority order
    targets         JSONB        NOT NULL,
    created_by      VARCHAR(255) NOT NULL,
    updated_by      VARCHAR(255) NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version         BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX ix_routing_rules_org_priority ON routing_rules (organization_id, priority, id);
CREATE UNIQUE INDEX ux_routing_rules_default ON routing_rules (organization_id) WHERE is_default;

-- One row per routed payment: which rule applied, every candidate considered and why.
CREATE TABLE routing_decisions (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id   BIGINT       NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    payment_reference VARCHAR(40),
    rule_id           BIGINT       REFERENCES routing_rules (id) ON DELETE SET NULL,
    rule_name         VARCHAR(120) NOT NULL,
    strategy          VARCHAR(30)  NOT NULL,
    chosen_provider   VARCHAR(60)  NOT NULL,
    failed_over       BOOLEAN      NOT NULL DEFAULT FALSE,
    candidates        JSONB        NOT NULL DEFAULT '[]'::jsonb,
    reasons           JSONB        NOT NULL DEFAULT '[]'::jsonb,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_routing_decisions_payment ON routing_decisions (organization_id, payment_reference);
CREATE INDEX ix_routing_decisions_org_created ON routing_decisions (organization_id, created_at DESC);

-- Each provider attempt of a routed payment. Failed attempts also feed the circuit breaker.
CREATE TABLE routing_attempts (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id BIGINT      NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    decision_id     BIGINT      NOT NULL REFERENCES routing_decisions (id) ON DELETE CASCADE,
    attempt_no      INT         NOT NULL,
    provider_code   VARCHAR(60) NOT NULL,
    outcome         VARCHAR(30) NOT NULL CHECK (outcome IN ('ROUTED', 'FAILED')),
    failure_code    VARCHAR(60),
    reason          VARCHAR(200),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ux_routing_attempts_no UNIQUE (decision_id, attempt_no)
);
CREATE INDEX ix_routing_attempts_provider ON routing_attempts (organization_id, provider_code, created_at DESC);

ALTER TABLE routing_rules ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON routing_rules USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE routing_decisions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON routing_decisions USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE routing_attempts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON routing_attempts USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
