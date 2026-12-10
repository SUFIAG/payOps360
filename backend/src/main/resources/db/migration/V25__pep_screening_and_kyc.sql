-- PEP screening and KYC (customer due diligence).
--
-- 1. PEP becomes a list source next to OFAC_SDN and UN_CONSOLIDATED. The list is optional and
--    licensed: it is loaded only when payops.screening.pep-url is configured.
-- 2. kyc_profiles: one due-diligence record per customer reference. Screened against sanctions and
--    PEP lists on create, on demand and by the daily re-screening job; risk-rated LOW / MEDIUM / HIGH;
--    VERIFIED profiles are due for review after 3 / 2 / 1 years and expire when the date passes.
-- 3. kyc_events: the history of every profile (append-only).
-- 4. kyc_settings: per organisation, the inbound webhook endpoint for a KYC vendor (random endpoint
--    id plus an HMAC secret, stored encrypted). kyc_webhook_events stops replays of the same event.

ALTER TABLE sanctions_entries DROP CONSTRAINT IF EXISTS sanctions_entries_list_source_check;
ALTER TABLE sanctions_entries ADD CONSTRAINT sanctions_entries_list_source_check
    CHECK (list_source IN ('OFAC_SDN', 'UN_CONSOLIDATED', 'PEP'));
ALTER TABLE sanctions_list_versions DROP CONSTRAINT IF EXISTS sanctions_list_versions_source_check;
ALTER TABLE sanctions_list_versions ADD CONSTRAINT sanctions_list_versions_source_check
    CHECK (source IN ('OFAC_SDN', 'UN_CONSOLIDATED', 'PEP'));
ALTER TABLE screening_hits DROP CONSTRAINT IF EXISTS screening_hits_list_source_check;
ALTER TABLE screening_hits ADD CONSTRAINT screening_hits_list_source_check
    CHECK (list_source IN ('OFAC_SDN', 'UN_CONSOLIDATED', 'PEP', 'COUNTRY'));

CREATE TABLE kyc_profiles (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id),
    customer_ref       VARCHAR(100)  NOT NULL,
    party_type         VARCHAR(12)   NOT NULL CHECK (party_type IN ('INDIVIDUAL', 'BUSINESS')),
    full_name          VARCHAR(200)  NOT NULL,
    country            VARCHAR(2),
    date_of_birth      DATE,
    registration_no    VARCHAR(60),
    status             VARCHAR(12)   NOT NULL CHECK (status IN ('PENDING', 'VERIFIED', 'REJECTED', 'EXPIRED')),
    risk_level         VARCHAR(8)    NOT NULL CHECK (risk_level IN ('LOW', 'MEDIUM', 'HIGH')),
    risk_reasons       TEXT[]        NOT NULL DEFAULT '{}',
    pep_match          BOOLEAN       NOT NULL DEFAULT FALSE,
    sanctions_match    BOOLEAN       NOT NULL DEFAULT FALSE,
    screening_detail   VARCHAR(1000),
    last_screened_at   TIMESTAMPTZ,
    provider           VARCHAR(40),
    provider_ref       VARCHAR(120),
    provider_status    VARCHAR(12),
    created_by_email   VARCHAR(320)  NOT NULL,
    decided_by_email   VARCHAR(320),
    decision_note      VARCHAR(1000),
    verified_at        TIMESTAMPTZ,
    next_review_at     TIMESTAMPTZ,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ux_kyc_profiles_customer UNIQUE (organization_id, customer_ref)
);
CREATE INDEX ix_kyc_profiles_org ON kyc_profiles (organization_id, status, updated_at DESC);
CREATE INDEX ix_kyc_profiles_review ON kyc_profiles (next_review_at) WHERE status = 'VERIFIED';
CREATE INDEX ix_kyc_profiles_screened ON kyc_profiles (last_screened_at NULLS FIRST, id)
    WHERE status IN ('PENDING', 'VERIFIED');

CREATE TABLE kyc_events (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id),
    profile_id         BIGINT        NOT NULL REFERENCES kyc_profiles (id),
    type               VARCHAR(20)   NOT NULL,
    from_status        VARCHAR(12),
    to_status          VARCHAR(12),
    actor              VARCHAR(320)  NOT NULL,
    note               VARCHAR(1000),
    occurred_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_kyc_events_profile ON kyc_events (profile_id, id);

CREATE FUNCTION kyc_events_append_only() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'kyc_events is append-only: % is not allowed', TG_OP;
END;
$$;
CREATE TRIGGER trg_kyc_events_no_change BEFORE UPDATE OR DELETE ON kyc_events
    FOR EACH ROW EXECUTE FUNCTION kyc_events_append_only();

CREATE TABLE kyc_settings (
    organization_id    BIGINT        PRIMARY KEY REFERENCES organizations (id),
    endpoint_id        UUID          NOT NULL UNIQUE,
    secret_enc         TEXT          NOT NULL,
    rotated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE kyc_webhook_events (
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id),
    event_id           VARCHAR(120)  NOT NULL,
    received_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id, event_id)
);

ALTER TABLE kyc_profiles ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON kyc_profiles USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE kyc_events ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON kyc_events USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE kyc_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON kyc_settings USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE kyc_webhook_events ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON kyc_webhook_events USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
