-- Phase 5b: public platform status page (status incidents, maintenance windows, component
-- overrides). SOC 2 evidence export needs no table: it reads existing data and writes an
-- EVIDENCE_EXPORTED audit entry.
--
-- Why these tables have NO row-level security:
--   They describe the PayOps360 platform itself, not any customer's data. Every visitor of
--   the public /status page (no login, so no tenant scope at all) must read the same rows,
--   and TenantScope.none() would hide every RLS-protected row. Writes are restricted in the
--   application instead: only users holding OPS_MANAGE who belong to the platform operator
--   organisation (payops.ops.operator-organization-id) may change them, and every change is
--   audited (STATUS_INCIDENT_PUBLISHED) in the operator organisation's audit chain.
--   No column holds tenant data: created_by / set_by point at operator staff only.

CREATE TABLE status_incidents (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_id       UUID         NOT NULL UNIQUE,
    kind            VARCHAR(12)  NOT NULL CHECK (kind IN ('INCIDENT', 'MAINTENANCE')),
    state           VARCHAR(16)  NOT NULL CHECK (state IN ('INVESTIGATING', 'IDENTIFIED', 'MONITORING', 'RESOLVED',
                                                           'SCHEDULED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')),
    impact          VARCHAR(16)  NOT NULL CHECK (impact IN ('OPERATIONAL', 'DEGRADED', 'PARTIAL_OUTAGE', 'MAJOR_OUTAGE')),
    title_en        VARCHAR(200) NOT NULL,
    title_ar        VARCHAR(200),
    components      TEXT[]       NOT NULL DEFAULT '{}',
    scheduled_start TIMESTAMPTZ,
    scheduled_end   TIMESTAMPTZ,
    started_at      TIMESTAMPTZ  NOT NULL,
    resolved_at     TIMESTAMPTZ,
    created_by      BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_status_incident_window CHECK (
        kind <> 'MAINTENANCE' OR (scheduled_start IS NOT NULL AND scheduled_end > scheduled_start))
);
-- The status page reads open items plus everything resolved in the last 14 days.
CREATE INDEX ix_status_incidents_open ON status_incidents (started_at DESC) WHERE resolved_at IS NULL;
CREATE INDEX ix_status_incidents_resolved ON status_incidents (resolved_at DESC) WHERE resolved_at IS NOT NULL;

CREATE TABLE status_incident_updates (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    incident_id BIGINT        NOT NULL REFERENCES status_incidents (id) ON DELETE CASCADE,
    state       VARCHAR(16)   NOT NULL,
    body_en     VARCHAR(4000) NOT NULL,
    body_ar     VARCHAR(4000),
    created_by  BIGINT        REFERENCES users (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_status_incident_updates_incident ON status_incident_updates (incident_id, created_at);

-- Manual override of a component's computed status (e.g. a flapping probe, or an outage of a
-- dependency the probes cannot see). At most one per component; optional expiry.
CREATE TABLE status_component_overrides (
    component  VARCHAR(30)  PRIMARY KEY CHECK (component IN ('API', 'DATABASE', 'REDIS', 'BACKGROUND_JOBS',
                                                              'OUTBOUND_EMAIL', 'PROVIDER_WEBHOOKS')),
    status     VARCHAR(16)  NOT NULL CHECK (status IN ('OPERATIONAL', 'DEGRADED', 'PARTIAL_OUTAGE', 'MAJOR_OUTAGE')),
    reason_en  VARCHAR(500) NOT NULL,
    reason_ar  VARCHAR(500),
    expires_at TIMESTAMPTZ,
    set_by     BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    set_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- The runtime role gets DML through the default privileges of V9; spelled out here so the
-- grant is visible next to the tables (no UPDATE/DELETE restrictions are needed: these are
-- not audit records, the audit chain records every change).
GRANT SELECT, INSERT, UPDATE, DELETE ON status_incidents, status_incident_updates, status_component_overrides
    TO payops_app;
