-- Invoicing of the platform's own subscription fees (the tenants are the customers).
--
-- 1. billing_profiles: the tenant's legal buyer details (name, VAT and CR numbers, address).
--    With a VAT number the invoice is a STANDARD tax invoice; without one it is SIMPLIFIED.
-- 2. invoices: one tax invoice per frozen monthly statement with a positive total, and credit
--    notes that cancel an invoice in full. Numbers are gap-free per series and year
--    (INV-2026-000001, CN-2026-000001) from invoice_counters, taken inside the issuing transaction.
--    Seller and buyer details are snapshotted at issue. Each document carries the ZATCA phase 1
--    QR payload (TLV, base64). Issued documents are immutable: only the payment and void fields
--    can change, and rows can never be deleted.

CREATE TABLE billing_profiles (
    organization_id  BIGINT        PRIMARY KEY REFERENCES organizations (id),
    legal_name       VARCHAR(200)  NOT NULL,
    vat_number       VARCHAR(15),
    cr_number        VARCHAR(20),
    address_line     VARCHAR(200),
    city             VARCHAR(80),
    postal_code      VARCHAR(10),
    country          VARCHAR(2)    NOT NULL DEFAULT 'SA',
    billing_email    VARCHAR(320),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE invoice_counters (
    series      VARCHAR(20)  PRIMARY KEY,
    last_value  BIGINT       NOT NULL CHECK (last_value >= 0)
);

CREATE TABLE invoices (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id      BIGINT        NOT NULL REFERENCES organizations (id),
    number               VARCHAR(30)   NOT NULL UNIQUE,
    kind                 VARCHAR(12)   NOT NULL CHECK (kind IN ('INVOICE', 'CREDIT_NOTE')),
    invoice_type         VARCHAR(10)   NOT NULL CHECK (invoice_type IN ('STANDARD', 'SIMPLIFIED')),
    status               VARCHAR(10)   NOT NULL CHECK (status IN ('ISSUED', 'PAID', 'VOIDED')),
    period_month         DATE          NOT NULL,
    original_invoice_id  BIGINT        REFERENCES invoices (id),
    currency             VARCHAR(3)    NOT NULL,
    subtotal_minor       BIGINT        NOT NULL CHECK (subtotal_minor >= 0),
    vat_minor            BIGINT        NOT NULL CHECK (vat_minor >= 0),
    total_minor          BIGINT        NOT NULL CHECK (total_minor = subtotal_minor + vat_minor),
    lines                JSONB         NOT NULL,
    seller               JSONB         NOT NULL,
    buyer                JSONB         NOT NULL,
    issued_at            TIMESTAMPTZ   NOT NULL,
    supply_date          DATE          NOT NULL,
    due_date             DATE          NOT NULL,
    qr_tlv               TEXT          NOT NULL,
    paid_at              TIMESTAMPTZ,
    payment_reference    VARCHAR(120),
    voided_at            TIMESTAMPTZ,
    void_reason          VARCHAR(500),
    CONSTRAINT ck_invoices_credit_note CHECK ((kind = 'CREDIT_NOTE') = (original_invoice_id IS NOT NULL))
);
CREATE UNIQUE INDEX ux_invoices_period ON invoices (organization_id, period_month) WHERE kind = 'INVOICE';
CREATE UNIQUE INDEX ux_invoices_credit_note ON invoices (original_invoice_id) WHERE kind = 'CREDIT_NOTE';
CREATE INDEX ix_invoices_org ON invoices (organization_id, issued_at DESC);
CREATE INDEX ix_invoices_issued ON invoices (issued_at);

CREATE FUNCTION invoices_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'invoices: % is not allowed; issue a credit note instead', TG_OP;
    END IF;
    IF (NEW.organization_id, NEW.number, NEW.kind, NEW.invoice_type, NEW.period_month, NEW.original_invoice_id,
        NEW.currency, NEW.subtotal_minor, NEW.vat_minor, NEW.total_minor, NEW.lines, NEW.seller, NEW.buyer,
        NEW.issued_at, NEW.supply_date, NEW.due_date, NEW.qr_tlv)
        IS DISTINCT FROM
       (OLD.organization_id, OLD.number, OLD.kind, OLD.invoice_type, OLD.period_month, OLD.original_invoice_id,
        OLD.currency, OLD.subtotal_minor, OLD.vat_minor, OLD.total_minor, OLD.lines, OLD.seller, OLD.buyer,
        OLD.issued_at, OLD.supply_date, OLD.due_date, OLD.qr_tlv) THEN
        RAISE EXCEPTION 'invoices: an issued document cannot be changed; issue a credit note instead';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_invoices_guard BEFORE UPDATE OR DELETE ON invoices
    FOR EACH ROW EXECUTE FUNCTION invoices_guard();
CREATE TRIGGER trg_invoices_no_truncate BEFORE TRUNCATE ON invoices
    FOR EACH STATEMENT EXECUTE FUNCTION invoices_guard();

ALTER TABLE billing_profiles ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON billing_profiles USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE invoices ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON invoices USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
