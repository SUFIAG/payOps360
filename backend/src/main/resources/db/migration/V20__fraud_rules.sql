-- Real-time fraud scoring and rules engine (roadmap Phase 5c).
--
-- 1. fraud_rule_sets: append-only, versioned rule sets per organisation. Every edit inserts a
--    new version; the highest version is the one in force. Rules are stored as a JSON array.
-- 2. fraud_list_entries: block / allow lists (customer, country, BIN, e-mail domain) with an
--    optional expiry. An allow-list match short-circuits evaluation to ALLOW.
-- 3. fraud_cases: REVIEW and BLOCK decisions (and shadow-mode would-be decisions) with the
--    reasons, the rule-set version and the reviewer's decision.
-- 4. payments: the fraud decision recorded at ingestion, the rule-set version used and the
--    fraud hold flag. NULL decision = ingested before this migration or not evaluated.
--    payments is not partitioned (see V8), so a plain ALTER is enough.

CREATE TABLE fraud_rule_sets (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id   BIGINT       NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    version           INT          NOT NULL CHECK (version > 0),
    rules             JSONB        NOT NULL DEFAULT '[]',
    review_threshold  INT          NOT NULL CHECK (review_threshold > 0),
    block_threshold   INT          NOT NULL CHECK (block_threshold > review_threshold),
    note              VARCHAR(500),
    created_by        VARCHAR(320) NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ux_fraud_rule_sets_version UNIQUE (organization_id, version)
);

CREATE TABLE fraud_list_entries (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id  BIGINT       NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    list_type        VARCHAR(8)   NOT NULL CHECK (list_type IN ('BLOCK', 'ALLOW')),
    kind             VARCHAR(16)  NOT NULL CHECK (kind IN ('CUSTOMER', 'COUNTRY', 'BIN', 'EMAIL_DOMAIN')),
    value            VARCHAR(140) NOT NULL,
    note             VARCHAR(500),
    expires_at       TIMESTAMPTZ,
    created_by       VARCHAR(320) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ux_fraud_list_entries UNIQUE (organization_id, list_type, kind, value)
);

CREATE TABLE fraud_cases (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    payment_reference  VARCHAR(40)   NOT NULL,
    decision           VARCHAR(8)    NOT NULL CHECK (decision IN ('REVIEW', 'BLOCK')),
    status             VARCHAR(10)   NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'DECLINED', 'BLOCKED', 'SHADOW')),
    score              INT           NOT NULL,
    rule_set_version   INT,
    reasons            JSONB         NOT NULL DEFAULT '[]',
    amount             NUMERIC(19, 4) NOT NULL,
    currency           VARCHAR(3)    NOT NULL,
    customer_ref       VARCHAR(100)  NOT NULL,
    country            VARCHAR(2),
    reviewed_by        VARCHAR(320),
    review_note        VARCHAR(1000),
    reviewed_at        TIMESTAMPTZ,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK ((status IN ('APPROVED', 'DECLINED')) = (reviewed_at IS NOT NULL))
);
CREATE INDEX ix_fraud_cases_org_status ON fraud_cases (organization_id, status, created_at DESC);
CREATE INDEX ix_fraud_cases_payment ON fraud_cases (organization_id, payment_reference);

ALTER TABLE fraud_rule_sets ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON fraud_rule_sets USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE fraud_list_entries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON fraud_list_entries USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE fraud_cases ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON fraud_cases USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));

-- ------------------------------------------------------------------ payment outcome
ALTER TABLE payments ADD COLUMN fraud_decision VARCHAR(8) CHECK (fraud_decision IN ('ALLOW', 'REVIEW', 'BLOCK'));
ALTER TABLE payments ADD COLUMN fraud_score INT;
ALTER TABLE payments ADD COLUMN fraud_rule_version INT;
ALTER TABLE payments ADD COLUMN fraud_hold BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX ix_payments_fraud_hold ON payments (organization_id) WHERE fraud_hold;
