-- GCC market readiness (roadmap Phase 3).
--
-- 1. Tenant regional defaults: time zone, default language and SAR as the default base
--    currency for new organisations. Existing organisations keep their currency.
-- 2. Per-user display preferences: language (null = organisation default) and calendar
--    (Gregorian or Hijri Umm al-Qura). All stored timestamps stay UTC.
-- 3. Commercial model: plan catalogue priced in SAR, subscription history per organisation
--    and frozen monthly usage statements. Usage itself is derived from the source tables
--    (payments, ai_interactions, users), so there is no counter that can drift.

-- ------------------------------------------------------------------ regional defaults
ALTER TABLE organizations ALTER COLUMN base_currency SET DEFAULT 'SAR';
ALTER TABLE organizations ADD COLUMN time_zone      VARCHAR(64) NOT NULL DEFAULT 'Asia/Riyadh';
ALTER TABLE organizations ADD COLUMN default_locale VARCHAR(8)  NOT NULL DEFAULT 'en'
    CHECK (default_locale IN ('en', 'ar'));

ALTER TABLE users ADD COLUMN locale   VARCHAR(8)  CHECK (locale IN ('en', 'ar'));
ALTER TABLE users ADD COLUMN calendar VARCHAR(16) NOT NULL DEFAULT 'GREGORIAN'
    CHECK (calendar IN ('GREGORIAN', 'HIJRI'));

-- --------------------------------------------------------------------- plan catalogue
-- Global reference data (no organisation column, no row-level security). Prices are in
-- halalas (1 SAR = 100 halalas), VAT exclusive. A NULL limit means unlimited.
CREATE TABLE billing_plans (
    code                       VARCHAR(20)  PRIMARY KEY,
    display_order              INT          NOT NULL,
    monthly_price_halalas      BIGINT       NOT NULL CHECK (monthly_price_halalas >= 0),
    currency                   VARCHAR(3)   NOT NULL DEFAULT 'SAR',
    included_payments          BIGINT       CHECK (included_payments IS NULL OR included_payments >= 0),
    overage_per_1000_halalas   BIGINT       NOT NULL DEFAULT 0 CHECK (overage_per_1000_halalas >= 0),
    seat_limit                 INT          CHECK (seat_limit IS NULL OR seat_limit > 0),
    ai_token_limit             BIGINT       CHECK (ai_token_limit IS NULL OR ai_token_limit >= 0),
    active                     BOOLEAN      NOT NULL DEFAULT TRUE
);

INSERT INTO billing_plans (code, display_order, monthly_price_halalas, included_payments, overage_per_1000_halalas,
                           seat_limit, ai_token_limit)
VALUES ('STARTER', 1, 190000, 50000, 4000, 5, 1000000),
       ('GROWTH', 2, 750000, 500000, 3000, 25, 10000000),
       ('ENTERPRISE', 3, 2500000, NULL, 0, NULL, 50000000);

-- ---------------------------------------------------------------- subscription history
-- One row per plan period. The current plan is the row with effective_to IS NULL.
-- An organisation without a row is on the configured default plan.
CREATE TABLE billing_subscriptions (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id  BIGINT       NOT NULL REFERENCES organizations (id),
    plan_code        VARCHAR(20)  NOT NULL REFERENCES billing_plans (code),
    effective_from   TIMESTAMPTZ  NOT NULL,
    effective_to     TIMESTAMPTZ,
    changed_by       VARCHAR(320) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK (effective_to IS NULL OR effective_to > effective_from)
);
CREATE UNIQUE INDEX ux_billing_subscriptions_current ON billing_subscriptions (organization_id)
    WHERE effective_to IS NULL;
CREATE INDEX ix_billing_subscriptions_org ON billing_subscriptions (organization_id, effective_from DESC);

-- Tenants that already exist keep working without new limits: put them on GROWTH.
INSERT INTO billing_subscriptions (organization_id, plan_code, effective_from, changed_by)
SELECT id, 'GROWTH', created_at, 'migration:V11'
FROM organizations;

-- ------------------------------------------------------------------ usage statements
-- Frozen at the start of each month for the month before; never updated afterwards.
CREATE TABLE billing_statements (
    id                     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id        BIGINT       NOT NULL REFERENCES organizations (id),
    period_month           DATE         NOT NULL CHECK (period_month = date_trunc('month', period_month)::DATE),
    plan_code              VARCHAR(20)  NOT NULL,
    currency               VARCHAR(3)   NOT NULL,
    payments               BIGINT       NOT NULL,
    ai_tokens              BIGINT       NOT NULL,
    seats                  INT          NOT NULL,
    subtotal_halalas       BIGINT       NOT NULL,
    vat_halalas            BIGINT       NOT NULL,
    total_halalas          BIGINT       NOT NULL,
    lines                  JSONB        NOT NULL,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (organization_id, period_month)
);

-- Usage queries (payments created in a month) use ix_payments_org_created from V1.

-- ------------------------------------------------------------------- access control
-- Plans are reference data: the application reads them but never changes them.
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON billing_plans FROM payops_app;
-- Statements are append-only for the application.
REVOKE UPDATE, DELETE, TRUNCATE ON billing_statements FROM payops_app;

ALTER TABLE billing_subscriptions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON billing_subscriptions USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE billing_statements ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON billing_statements USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
