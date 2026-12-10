-- Phase 5c: scheduled and recurring payments.
--
-- payment_schedules holds the payment template and the recurrence rule. The runner claims due
-- schedules with SELECT ... FOR UPDATE SKIP LOCKED (next_run_at <= now, status ACTIVE).
-- payment_schedule_runs is the run history and the idempotency guard: one row per
-- (schedule, occurrence), whatever the outcome.

CREATE TABLE payment_schedules (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id       BIGINT        NOT NULL REFERENCES organizations (id),
    name                  VARCHAR(120)  NOT NULL,
    amount                NUMERIC(19,4) NOT NULL CHECK (amount > 0),
    currency              VARCHAR(3)    NOT NULL,
    method                VARCHAR(30)   NOT NULL,
    provider_code         VARCHAR(50)   NOT NULL,
    customer_ref          VARCHAR(100)  NOT NULL,
    description           VARCHAR(500),
    country               VARCHAR(2),
    frequency             VARCHAR(10)   NOT NULL CHECK (frequency IN ('ONCE', 'DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY')),
    day_of_week           SMALLINT      CHECK (day_of_week BETWEEN 1 AND 7),
    day_of_month          SMALLINT      CHECK (day_of_month BETWEEN 1 AND 31),
    month_of_year         SMALLINT      CHECK (month_of_year BETWEEN 1 AND 12),
    start_date            DATE          NOT NULL,
    end_date              DATE,
    max_occurrences       INT           CHECK (max_occurrences > 0),
    time_of_day           TIME          NOT NULL,
    time_zone             VARCHAR(64)   NOT NULL,
    status                VARCHAR(12)   NOT NULL CHECK (status IN ('ACTIVE', 'PAUSED', 'COMPLETED', 'CANCELLED')),
    next_run_at           TIMESTAMPTZ,
    last_run_at           TIMESTAMPTZ,
    occurrences_run       INT           NOT NULL DEFAULT 0,
    consecutive_failures  INT           NOT NULL DEFAULT 0,
    pause_reason          VARCHAR(500),
    created_by            BIGINT        REFERENCES users (id) ON DELETE SET NULL,
    created_by_email      VARCHAR(320)  NOT NULL,
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version               BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_payment_schedules_end CHECK (end_date IS NULL OR end_date >= start_date)
);
CREATE INDEX ix_payment_schedules_org_status ON payment_schedules (organization_id, status, created_at DESC);
-- The runner's poll: only active schedules with a next run.
CREATE INDEX ix_payment_schedules_due ON payment_schedules (next_run_at) WHERE status = 'ACTIVE';

CREATE TABLE payment_schedule_runs (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id    BIGINT        NOT NULL REFERENCES organizations (id),
    schedule_id        BIGINT        NOT NULL REFERENCES payment_schedules (id) ON DELETE CASCADE,
    occurrence_at      TIMESTAMPTZ   NOT NULL,
    status             VARCHAR(10)   NOT NULL CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'SKIPPED')),
    trigger_type       VARCHAR(10)   NOT NULL CHECK (trigger_type IN ('SCHEDULED', 'MANUAL')),
    payment_reference  VARCHAR(40),
    error              VARCHAR(500),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    finished_at        TIMESTAMPTZ,
    CONSTRAINT ux_payment_schedule_runs_occurrence UNIQUE (schedule_id, occurrence_at)
);
CREATE INDEX ix_payment_schedule_runs_schedule ON payment_schedule_runs (schedule_id, occurrence_at DESC);

ALTER TABLE payment_schedules ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payment_schedules USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE payment_schedule_runs ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payment_schedule_runs USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
