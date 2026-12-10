-- Durable reconciliation queue (roadmap Phase 2).
-- A settlement import inserts its matching job in the same transaction as the batch, so
-- a committed batch always has a job, and a job survives restarts and deploys. Any
-- backend instance may run a job: workers claim with FOR UPDATE SKIP LOCKED and hold a
-- lease; a job whose worker died is reclaimed once the lease expires.
CREATE TABLE recon_jobs (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id BIGINT       NOT NULL REFERENCES organizations (id),
    batch_id        BIGINT       NOT NULL REFERENCES settlement_batches (id),
    status          VARCHAR(10)  NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')),
    attempts        INT          NOT NULL DEFAULT 0,
    max_attempts    INT          NOT NULL DEFAULT 5,
    run_after       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    locked_by       VARCHAR(100),
    locked_until    TIMESTAMPTZ,
    last_error      VARCHAR(500),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- At most one open job per batch: re-submitting a queued or running batch is a no-op.
CREATE UNIQUE INDEX ux_recon_jobs_open ON recon_jobs (batch_id) WHERE status IN ('QUEUED', 'RUNNING');
-- Claim path: due queued jobs and expired leases.
CREATE INDEX ix_recon_jobs_due ON recon_jobs (run_after) WHERE status = 'QUEUED';
CREATE INDEX ix_recon_jobs_lease ON recon_jobs (locked_until) WHERE status = 'RUNNING';
-- Retention of finished jobs.
CREATE INDEX ix_recon_jobs_finished ON recon_jobs (updated_at) WHERE status IN ('DONE', 'FAILED');
