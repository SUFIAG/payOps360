-- goAML STR filing.
--
-- 1. aml_goaml_settings: what the FIU assigned to the reporting entity (rentity id and branch), the
--    reporting person (MLRO), the FIU lookup codes used in every report (funds, transmode,
--    indicator codes per rule) and the submission mode. MANUAL: the MLRO downloads the XML and
--    uploads it on the FIU portal. HTTPS: PayOps360 posts the XML to the FIU endpoint set by the
--    platform operator (payops.aml.goaml.submission-url) with the tenant's credential, stored encrypted.
-- 2. aml_str_submissions: every submission attempt, with the FIU's answer.

CREATE TABLE aml_goaml_settings (
    organization_id            BIGINT        PRIMARY KEY REFERENCES organizations (id) ON DELETE CASCADE,
    rentity_id                 VARCHAR(50),
    rentity_branch             VARCHAR(255),
    reporting_first_name       VARCHAR(100),
    reporting_last_name        VARCHAR(100),
    reporting_email            VARCHAR(255),
    reporting_occupation       VARCHAR(255),
    currency_code_local        VARCHAR(3)    NOT NULL DEFAULT 'SAR',
    funds_code                 VARCHAR(20),
    transmode_codes            JSONB         NOT NULL DEFAULT '{}'::jsonb,
    indicator_codes            JSONB         NOT NULL DEFAULT '{}'::jsonb,
    submission_mode            VARCHAR(10)   NOT NULL DEFAULT 'MANUAL' CHECK (submission_mode IN ('MANUAL', 'HTTPS')),
    credential_encrypted       TEXT,
    updated_at                 TIMESTAMPTZ   NOT NULL,
    updated_by_email           VARCHAR(320)  NOT NULL
);

CREATE TABLE aml_str_submissions (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id  BIGINT        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    case_id          BIGINT        NOT NULL REFERENCES aml_cases (id),
    mode             VARCHAR(10)   NOT NULL,
    success          BOOLEAN       NOT NULL,
    http_status      INT,
    fiu_reference    VARCHAR(100),
    response_excerpt VARCHAR(1000),
    document_sha256  VARCHAR(64)   NOT NULL,
    submitted_by     BIGINT,
    submitted_by_email VARCHAR(320) NOT NULL,
    submitted_at     TIMESTAMPTZ   NOT NULL
);
CREATE INDEX ix_aml_str_submissions_case ON aml_str_submissions (case_id, submitted_at DESC);

ALTER TABLE aml_case_events DROP CONSTRAINT aml_case_events_event_type_check;
ALTER TABLE aml_case_events ADD CONSTRAINT aml_case_events_event_type_check CHECK (event_type IN
    ('CREATED', 'ALERT_ADDED', 'STATUS_CHANGED', 'ASSIGNED', 'NOTE', 'STR_FILED', 'STR_SUBMITTED'));

ALTER TABLE aml_goaml_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON aml_goaml_settings USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE aml_str_submissions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON aml_str_submissions USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
