-- Payouts and mass disbursements (roadmap Phase 5c).
--
-- 1. payout_beneficiaries: who can be paid. IBAN validated (ISO 13616 mod-97, Saudi rules) and the
--    beneficiary screened against the sanctions lists; a potential match blocks payouts until reviewed.
-- 2. payout_batches: maker-checker batches DRAFT -> PENDING_APPROVAL -> APPROVED -> PROCESSING ->
--    COMPLETED / PARTIALLY_FAILED / FAILED, or REJECTED / CANCELLED. A single payout is a batch of one.
-- 3. payout_items: one credit transfer each, executed by the payout processor job with retries.
-- 4. payout_settings / payout_approval_thresholds: debtor account for pain.001 and, per currency, the
--    batch total above which a second approver is required.

CREATE TABLE payout_beneficiaries (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id),
    name               VARCHAR(140)  NOT NULL,
    iban               VARCHAR(34)   NOT NULL,
    country            VARCHAR(2)    NOT NULL,
    currency           VARCHAR(3)    NOT NULL,
    bank_code          VARCHAR(10),
    bank_name          VARCHAR(120),
    email              VARCHAR(320),
    reference          VARCHAR(35),
    screening_status   VARCHAR(16)   NOT NULL CHECK (screening_status IN ('CLEAR', 'NOT_SCREENED', 'PENDING_REVIEW',
                                                                          'CLEARED', 'BLOCKED')),
    screening_detail   VARCHAR(500),
    screened_at        TIMESTAMPTZ,
    reviewed_by_email  VARCHAR(320),
    reviewed_at        TIMESTAMPTZ,
    review_note        VARCHAR(1000),
    active             BOOLEAN       NOT NULL DEFAULT TRUE,
    created_by         BIGINT,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version            BIGINT        NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_payout_beneficiaries_iban ON payout_beneficiaries (organization_id, iban) WHERE active;
CREATE INDEX ix_payout_beneficiaries_org ON payout_beneficiaries (organization_id, created_at DESC);

CREATE TABLE payout_batches (
    id                       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id          BIGINT        NOT NULL REFERENCES organizations (id),
    reference                VARCHAR(20)   NOT NULL UNIQUE,
    name                     VARCHAR(140)  NOT NULL,
    source                   VARCHAR(10)   NOT NULL CHECK (source IN ('API', 'CSV', 'SINGLE')),
    status                   VARCHAR(20)   NOT NULL CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED',
                                                                      'PROCESSING', 'COMPLETED', 'PARTIALLY_FAILED',
                                                                      'FAILED', 'REJECTED', 'CANCELLED')),
    second_approval_required BOOLEAN       NOT NULL DEFAULT FALSE,
    created_by               BIGINT        NOT NULL,
    created_by_email         VARCHAR(320)  NOT NULL,
    first_approved_by        BIGINT,
    first_approved_by_email  VARCHAR(320),
    first_approved_at        TIMESTAMPTZ,
    approved_by              BIGINT,
    approved_by_email        VARCHAR(320),
    approved_at              TIMESTAMPTZ,
    decided_by               BIGINT,
    decided_by_email         VARCHAR(320),
    decision_note            VARCHAR(500),
    submitted_at             TIMESTAMPTZ,
    processing_started_at    TIMESTAMPTZ,
    completed_at             TIMESTAMPTZ,
    item_count               INT           NOT NULL CHECK (item_count > 0),
    succeeded_count          INT           NOT NULL DEFAULT 0,
    failed_count             INT           NOT NULL DEFAULT 0,
    created_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version                  BIGINT        NOT NULL DEFAULT 0
);
CREATE INDEX ix_payout_batches_org ON payout_batches (organization_id, created_at DESC);
CREATE INDEX ix_payout_batches_status ON payout_batches (status) WHERE status IN ('APPROVED', 'PROCESSING');

CREATE TABLE payout_items (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id   BIGINT         NOT NULL REFERENCES organizations (id),
    batch_id          BIGINT         NOT NULL REFERENCES payout_batches (id) ON DELETE CASCADE,
    line_no           INT            NOT NULL,
    beneficiary_id    BIGINT         NOT NULL REFERENCES payout_beneficiaries (id),
    beneficiary_name  VARCHAR(140)   NOT NULL,
    iban              VARCHAR(34)    NOT NULL,
    country           VARCHAR(2)     NOT NULL,
    amount            NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
    currency          VARCHAR(3)     NOT NULL,
    end_to_end_id     VARCHAR(35)    NOT NULL,
    remittance        VARCHAR(140),
    status            VARCHAR(12)    NOT NULL CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY', 'SUCCEEDED',
                                                                'FAILED', 'CANCELLED')),
    attempts          INT            NOT NULL DEFAULT 0,
    next_attempt_at   TIMESTAMPTZ,
    external_id       VARCHAR(255),
    failure_code      VARCHAR(40),
    failure_reason    VARCHAR(500),
    completed_at      TIMESTAMPTZ,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ux_payout_items_line UNIQUE (batch_id, line_no)
);
CREATE INDEX ix_payout_items_batch ON payout_items (organization_id, batch_id, line_no);
CREATE INDEX ix_payout_items_due ON payout_items (next_attempt_at) WHERE status IN ('PENDING', 'RETRY', 'PROCESSING');

CREATE TABLE payout_settings (
    organization_id  BIGINT        PRIMARY KEY REFERENCES organizations (id),
    debtor_name      VARCHAR(140),
    debtor_iban      VARCHAR(34),
    debtor_bic       VARCHAR(11),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE payout_approval_thresholds (
    organization_id  BIGINT         NOT NULL REFERENCES organizations (id),
    currency         VARCHAR(3)     NOT NULL,
    amount           NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
    PRIMARY KEY (organization_id, currency)
);

ALTER TABLE payout_beneficiaries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payout_beneficiaries USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE payout_batches ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payout_batches USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE payout_items ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payout_items USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE payout_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payout_settings USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE payout_approval_thresholds ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payout_approval_thresholds USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
