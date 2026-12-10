-- Bank host-to-host payout rail.
--
-- With payops.payouts.rail=bank-h2h, a claimed payout item becomes SUBMITTED: it is written into an
-- ISO 20022 pain.001 file that is put in the bank's outbound folder (S3 behind AWS Transfer Family
-- SFTP, or a mounted directory). The bank's pain.002 status reports, read from the inbound folder or
-- uploaded by an approver, settle each item to SUCCEEDED or FAILED by its end-to-end id.

ALTER TABLE payout_items DROP CONSTRAINT payout_items_status_check;
ALTER TABLE payout_items ADD CONSTRAINT payout_items_status_check CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY',
    'SUBMITTED', 'SUCCEEDED', 'FAILED', 'CANCELLED'));

CREATE TABLE payout_bank_files (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id  BIGINT        REFERENCES organizations (id) ON DELETE CASCADE,
    direction        VARCHAR(3)    NOT NULL CHECK (direction IN ('OUT', 'IN')),
    file_name        VARCHAR(255)  NOT NULL,
    message_id       VARCHAR(100),
    sha256           VARCHAR(64)   NOT NULL,
    item_count       INT           NOT NULL DEFAULT 0,
    status           VARCHAR(12)   NOT NULL CHECK (status IN ('SENT', 'PROCESSED', 'REJECTED')),
    detail           VARCHAR(1000),
    created_at       TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ux_payout_bank_files UNIQUE (direction, file_name)
);
CREATE INDEX ix_payout_bank_files_org ON payout_bank_files (organization_id, created_at DESC);

ALTER TABLE payout_items ADD COLUMN bank_file_id BIGINT REFERENCES payout_bank_files (id);
CREATE INDEX ix_payout_items_unfiled ON payout_items (organization_id, batch_id) WHERE status = 'SUBMITTED' AND bank_file_id IS NULL;
CREATE INDEX ix_payout_items_e2e ON payout_items (end_to_end_id);

ALTER TABLE payout_bank_files ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payout_bank_files USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
