-- AML transaction monitoring (roadmap Phase 5a).
--
-- 1. aml_rules: per-tenant rule settings (enabled flag and thresholds). A rule without a row
--    runs with the built-in defaults (see com.payops.aml.domain.AmlRuleType).
-- 2. aml_cases: one active case (OPEN, INVESTIGATING, ESCALATED) per customer; alerts on a
--    customer with an active case join it. REPORTED cases carry the STR reference and filing time.
-- 3. aml_alerts: one row per payment and rule, idempotent (unique), so re-scanning a payment
--    never raises the same alert twice.
-- 4. aml_case_events: the case timeline (status changes, notes, assignment, STR filing).
-- 5. aml_scan_state: the global monitoring watermark (system table, no tenant column), a keyset
--    cursor (updated_at, id) over payments.

-- ----------------------------------------------------------------------------- rules
CREATE TABLE aml_rules (
    organization_id   BIGINT         NOT NULL REFERENCES organizations (id),
    rule_type         VARCHAR(30)    NOT NULL CHECK (rule_type IN ('STRUCTURING', 'LARGE_TRANSACTION', 'HIGH_VELOCITY',
                                         'HIGH_RISK_JURISDICTION', 'RAPID_IN_OUT', 'ROUND_AMOUNTS',
                                         'DORMANT_REACTIVATION', 'SANCTIONS_HIT')),
    enabled           BOOLEAN        NOT NULL DEFAULT TRUE,
    amount_threshold  NUMERIC(19, 4) CHECK (amount_threshold IS NULL OR amount_threshold > 0),
    window_hours      INT            CHECK (window_hours IS NULL OR window_hours BETWEEN 1 AND 2160),
    count_threshold   INT            CHECK (count_threshold IS NULL OR count_threshold BETWEEN 1 AND 10000),
    dormant_days      INT            CHECK (dormant_days IS NULL OR dormant_days BETWEEN 1 AND 3650),
    countries         TEXT[]         NOT NULL DEFAULT '{}',
    updated_by        VARCHAR(320),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id, rule_type)
);

-- ----------------------------------------------------------------------------- cases
CREATE TABLE aml_cases (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id     BIGINT        NOT NULL REFERENCES organizations (id),
    reference           VARCHAR(40)   NOT NULL UNIQUE,
    customer_ref        VARCHAR(100)  NOT NULL,
    status              VARCHAR(24)   NOT NULL CHECK (status IN ('OPEN', 'INVESTIGATING', 'ESCALATED', 'REPORTED',
                                                                 'CLOSED_FALSE_POSITIVE')),
    severity            VARCHAR(10)   NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    assignee_user_id    BIGINT,
    assignee_email      VARCHAR(320),
    sla_due_at          TIMESTAMPTZ   NOT NULL,
    escalated_by        BIGINT,
    escalated_by_email  VARCHAR(320),
    escalated_at        TIMESTAMPTZ,
    str_reference       VARCHAR(100),
    str_filed_at        TIMESTAMPTZ,
    closed_by           BIGINT,
    closed_by_email     VARCHAR(320),
    closed_at           TIMESTAMPTZ,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version             BIGINT        NOT NULL DEFAULT 0,
    CHECK ((status = 'REPORTED') = (str_reference IS NOT NULL AND str_filed_at IS NOT NULL)),
    CHECK ((status IN ('REPORTED', 'CLOSED_FALSE_POSITIVE')) = (closed_at IS NOT NULL))
);
-- One active case per customer: new alerts join it instead of opening another.
CREATE UNIQUE INDEX ux_aml_cases_active_customer ON aml_cases (organization_id, customer_ref)
    WHERE status IN ('OPEN', 'INVESTIGATING', 'ESCALATED');
CREATE INDEX ix_aml_cases_org_status ON aml_cases (organization_id, status, created_at DESC);
CREATE INDEX ix_aml_cases_org_customer ON aml_cases (organization_id, customer_ref, created_at DESC);

-- ---------------------------------------------------------------------------- alerts
CREATE TABLE aml_alerts (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id     BIGINT         NOT NULL REFERENCES organizations (id),
    case_id             BIGINT         NOT NULL REFERENCES aml_cases (id),
    payment_reference   VARCHAR(40)    NOT NULL,
    customer_ref        VARCHAR(100)   NOT NULL,
    rule_type           VARCHAR(30)    NOT NULL,
    severity            VARCHAR(10)    NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    reason              VARCHAR(500)   NOT NULL,
    related_references  TEXT[]         NOT NULL DEFAULT '{}',
    facts               JSONB          NOT NULL DEFAULT '{}'::jsonb,
    amount_sar          NUMERIC(19, 4) NOT NULL,
    observed_at         TIMESTAMPTZ    NOT NULL,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ux_aml_alert_payment_rule UNIQUE (organization_id, payment_reference, rule_type)
);
CREATE INDEX ix_aml_alerts_case ON aml_alerts (case_id, observed_at);
CREATE INDEX ix_aml_alerts_customer_rule ON aml_alerts (organization_id, customer_ref, rule_type, observed_at DESC);

-- ----------------------------------------------------------------------- case events
CREATE TABLE aml_case_events (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id BIGINT        NOT NULL REFERENCES organizations (id),
    case_id         BIGINT        NOT NULL REFERENCES aml_cases (id),
    event_type      VARCHAR(20)   NOT NULL CHECK (event_type IN ('CREATED', 'ALERT_ADDED', 'STATUS_CHANGED',
                                                                 'ASSIGNED', 'NOTE', 'STR_FILED')),
    from_status     VARCHAR(24),
    to_status       VARCHAR(24),
    note            VARCHAR(2000),
    actor_user_id   BIGINT,
    actor_email     VARCHAR(320)  NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_aml_case_events_case ON aml_case_events (case_id, id);

-- ------------------------------------------------------------------------- scan state
CREATE TABLE aml_scan_state (
    id              SMALLINT      PRIMARY KEY CHECK (id = 1),
    cursor_at       TIMESTAMPTZ   NOT NULL,
    cursor_id       BIGINT        NOT NULL,
    last_run_at     TIMESTAMPTZ,
    last_scanned    INT           NOT NULL DEFAULT 0,
    last_alerts     INT           NOT NULL DEFAULT 0
);
-- Start at the migration time: history is not back-scanned on upgrade.
INSERT INTO aml_scan_state (id, cursor_at, cursor_id) VALUES (1, now(), 0);

-- Keyset scan of payments in change order.
CREATE INDEX ix_payments_aml_scan ON payments (updated_at, id);

ALTER TABLE aml_rules ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON aml_rules USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE aml_cases ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON aml_cases USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE aml_alerts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON aml_alerts USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE aml_case_events ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON aml_case_events USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
