-- Sanctions screening (roadmap Phase 4).
--
-- 1. Global reference data: the OFAC SDN and UN consolidated lists, replaced per source in
--    one transaction by the daily refresh, plus a log of every refresh attempt. No
--    organisation column and no row-level security: every tenant screens against the same lists.
-- 2. Tenant data: potential matches waiting for (or carrying) a compliance decision. The
--    screened counterparty name is stored only here, when there is a hit (PDPL minimisation).
-- 3. payments.screening_status: outcome of screening the payment's counterparty. NULL means
--    the payment was not screened (no counterparty name or country supplied, or ingested
--    before this migration). payments is not partitioned (see V8), so a plain ALTER is enough.

-- ------------------------------------------------------------------- reference lists
CREATE TABLE sanctions_entries (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    list_source      VARCHAR(20)  NOT NULL CHECK (list_source IN ('OFAC_SDN', 'UN_CONSOLIDATED')),
    list_ref         VARCHAR(64)  NOT NULL,
    entry_type       VARCHAR(16)  NOT NULL CHECK (entry_type IN ('INDIVIDUAL', 'ENTITY', 'VESSEL', 'OTHER')),
    primary_name     TEXT         NOT NULL,
    normalized_name  TEXT         NOT NULL,
    aliases          TEXT[]       NOT NULL DEFAULT '{}',
    countries        TEXT[]       NOT NULL DEFAULT '{}',
    loaded_at        TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_sanctions_entries_source ON sanctions_entries (list_source, list_ref);

CREATE TABLE sanctions_list_versions (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source       VARCHAR(20)  NOT NULL CHECK (source IN ('OFAC_SDN', 'UN_CONSOLIDATED')),
    fetched_at   TIMESTAMPTZ  NOT NULL,
    entry_count  INT          NOT NULL CHECK (entry_count >= 0),
    sha256       VARCHAR(64),
    status       VARCHAR(16)  NOT NULL CHECK (status IN ('APPLIED', 'UNCHANGED', 'REJECTED', 'FAILED')),
    message      VARCHAR(500)
);
CREATE INDEX ix_sanctions_list_versions_source ON sanctions_list_versions (source, id DESC);

-- ---------------------------------------------------------------------- tenant hits
CREATE TABLE screening_hits (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id),
    payment_reference  VARCHAR(40)   NOT NULL,
    screened_name      VARCHAR(140),
    screened_country   VARCHAR(2),
    list_source        VARCHAR(20)   NOT NULL CHECK (list_source IN ('OFAC_SDN', 'UN_CONSOLIDATED', 'COUNTRY')),
    list_ref           VARCHAR(64)   NOT NULL,
    matched_name       TEXT          NOT NULL,
    score              NUMERIC(5, 4) NOT NULL CHECK (score >= 0 AND score <= 1),
    status             VARCHAR(16)   NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'FALSE_POSITIVE', 'CONFIRMED')),
    reviewed_by        VARCHAR(320),
    review_note        VARCHAR(1000),
    reviewed_at        TIMESTAMPTZ,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK ((status = 'OPEN') = (reviewed_at IS NULL))
);
CREATE INDEX ix_screening_hits_org_status ON screening_hits (organization_id, status, created_at DESC);
CREATE INDEX ix_screening_hits_payment ON screening_hits (organization_id, payment_reference);

ALTER TABLE screening_hits ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON screening_hits USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));

-- ------------------------------------------------------------------ payment outcome
ALTER TABLE payments ADD COLUMN screening_status VARCHAR(16)
    CHECK (screening_status IN ('CLEAR', 'POTENTIAL_MATCH', 'CONFIRMED_MATCH', 'NOT_SCREENED'));
CREATE INDEX ix_payments_screening_review ON payments (organization_id, screening_status)
    WHERE screening_status IN ('POTENTIAL_MATCH', 'CONFIRMED_MATCH');
