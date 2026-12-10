-- ZATCA e-invoicing phase 2 (integration) for the platform's own tax invoices.
--
-- zatca_egs: the one e-invoice generation solution unit of the platform operator. Its secp256k1
--   private key and the CSID credentials are stored encrypted (AES-GCM, application key). icv and
--   last_invoice_hash are the invoice counter and the hash chain (PIH); both only move forward.
-- invoice_zatca: the signed UBL 2.1 document of each invoice or credit note issued after onboarding,
--   with its position in the chain and the clearance (STANDARD) or reporting (SIMPLIFIED) outcome.
--   A signed document never changes; only the submission fields do.

CREATE TABLE zatca_egs (
    id                           SMALLINT      PRIMARY KEY CHECK (id = 1),
    environment                  VARCHAR(12)   NOT NULL CHECK (environment IN ('SANDBOX', 'SIMULATION', 'PRODUCTION')),
    status                       VARCHAR(12)   NOT NULL CHECK (status IN ('ONBOARDING', 'ACTIVE', 'FAILED')),
    egs_serial                   VARCHAR(120)  NOT NULL,
    private_key_encrypted        TEXT          NOT NULL,
    csr                          TEXT          NOT NULL,
    compliance_request_id        VARCHAR(100),
    compliance_token_encrypted   TEXT,
    compliance_secret_encrypted  TEXT,
    production_token_encrypted   TEXT,
    production_secret_encrypted  TEXT,
    certificate                  TEXT,
    certificate_expires_at       TIMESTAMPTZ,
    icv                          BIGINT        NOT NULL DEFAULT 0 CHECK (icv >= 0),
    last_invoice_hash            VARCHAR(100)  NOT NULL,
    activated_at                 TIMESTAMPTZ,
    detail                       VARCHAR(2000),
    updated_at                   TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE invoice_zatca (
    invoice_id       BIGINT        PRIMARY KEY REFERENCES invoices (id),
    organization_id  BIGINT        NOT NULL REFERENCES organizations (id),
    icv              BIGINT        NOT NULL UNIQUE,
    uuid             UUID          NOT NULL UNIQUE,
    invoice_hash     VARCHAR(100)  NOT NULL,
    previous_hash    VARCHAR(100)  NOT NULL,
    signed_xml       TEXT          NOT NULL,
    qr_tlv           TEXT          NOT NULL,
    status           VARCHAR(12)   NOT NULL CHECK (status IN ('PENDING', 'CLEARED', 'REPORTED', 'REJECTED')),
    cleared_xml      TEXT,
    warnings         JSONB,
    errors           JSONB,
    attempts         INT           NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ   NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL,
    submitted_at     TIMESTAMPTZ
);
CREATE INDEX ix_invoice_zatca_due ON invoice_zatca (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX ix_invoice_zatca_org ON invoice_zatca (organization_id);

CREATE FUNCTION invoice_zatca_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'invoice_zatca: % is not allowed', TG_OP;
    END IF;
    IF (NEW.invoice_id, NEW.organization_id, NEW.icv, NEW.uuid, NEW.invoice_hash, NEW.previous_hash, NEW.signed_xml,
        NEW.qr_tlv, NEW.created_at)
        IS DISTINCT FROM
       (OLD.invoice_id, OLD.organization_id, OLD.icv, OLD.uuid, OLD.invoice_hash, OLD.previous_hash, OLD.signed_xml,
        OLD.qr_tlv, OLD.created_at) THEN
        RAISE EXCEPTION 'invoice_zatca: a signed document cannot be changed';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_invoice_zatca_guard BEFORE UPDATE OR DELETE ON invoice_zatca
    FOR EACH ROW EXECUTE FUNCTION invoice_zatca_guard();

ALTER TABLE invoice_zatca ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON invoice_zatca USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
