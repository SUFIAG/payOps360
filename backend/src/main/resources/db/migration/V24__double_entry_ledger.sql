-- Double-entry ledger.
--
-- 1. ledger_accounts: chart of accounts per organisation. System accounts (BANK, PROVIDER_CLEARING,
--    SALES, REFUNDS, CHARGEBACKS, DISBURSEMENTS) are created on first use; users may add their own.
-- 2. ledger_entries: one journal entry each. Automatic entries carry a source key (kind + source_ref),
--    unique per organisation, so a payment, refund or payout item is posted exactly once.
-- 3. ledger_lines: the debit and credit lines of an entry. Each line is one side only, positive.
--
-- Invariants enforced by the database, not only by the application:
--   * every entry balances per currency (sum of debits = sum of credits) and has at least two lines;
--     checked by a DEFERRABLE constraint trigger at commit, so lines can be inserted one by one;
--   * entries and lines are append-only: UPDATE, DELETE and TRUNCATE are refused. A mistake is
--     corrected with a reversing entry, never by editing history;
--   * an entry may not be dated on or before the organisation's period lock (ledger_period_locks).
-- 4. ledger_sync_state: keyset cursors (updated_at, id) of the posting job over payments, refunds
--    and payout_items. They start at the epoch so existing history is posted once on upgrade.

CREATE TABLE ledger_accounts (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id  BIGINT        NOT NULL REFERENCES organizations (id),
    code             VARCHAR(20)   NOT NULL,
    name             VARCHAR(120)  NOT NULL,
    type             VARCHAR(10)   NOT NULL CHECK (type IN ('ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE')),
    system           BOOLEAN       NOT NULL DEFAULT FALSE,
    active           BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ux_ledger_accounts_code UNIQUE (organization_id, code)
);

CREATE TABLE ledger_entries (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id  BIGINT        NOT NULL REFERENCES organizations (id),
    kind             VARCHAR(20)   NOT NULL CHECK (kind IN ('PAYMENT_CAPTURE', 'PAYMENT_SETTLE', 'REFUND', 'CHARGEBACK',
                                                            'PAYOUT', 'MANUAL', 'REVERSAL')),
    source_ref       VARCHAR(60),
    description      VARCHAR(300)  NOT NULL,
    effective_at     TIMESTAMPTZ   NOT NULL,
    posted_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    posted_by        BIGINT,
    posted_by_email  VARCHAR(320)  NOT NULL,
    reverses_entry_id BIGINT       REFERENCES ledger_entries (id),
    CONSTRAINT ck_ledger_entries_reversal CHECK ((kind = 'REVERSAL') = (reverses_entry_id IS NOT NULL))
);
CREATE UNIQUE INDEX ux_ledger_entries_source ON ledger_entries (organization_id, kind, source_ref)
    WHERE source_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_ledger_entries_reversal ON ledger_entries (reverses_entry_id)
    WHERE reverses_entry_id IS NOT NULL;
CREATE INDEX ix_ledger_entries_org ON ledger_entries (organization_id, effective_at DESC, id DESC);

CREATE TABLE ledger_lines (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id  BIGINT         NOT NULL REFERENCES organizations (id),
    entry_id         BIGINT         NOT NULL REFERENCES ledger_entries (id),
    account_id       BIGINT         NOT NULL REFERENCES ledger_accounts (id),
    currency         VARCHAR(3)     NOT NULL,
    debit            NUMERIC(19, 4) NOT NULL DEFAULT 0 CHECK (debit >= 0),
    credit           NUMERIC(19, 4) NOT NULL DEFAULT 0 CHECK (credit >= 0),
    CONSTRAINT ck_ledger_lines_one_side CHECK ((debit > 0 AND credit = 0) OR (credit > 0 AND debit = 0))
);
CREATE INDEX ix_ledger_lines_entry ON ledger_lines (entry_id);
CREATE INDEX ix_ledger_lines_account ON ledger_lines (organization_id, account_id, currency);

CREATE TABLE ledger_period_locks (
    organization_id  BIGINT        PRIMARY KEY REFERENCES organizations (id),
    locked_through   DATE          NOT NULL,
    locked_by_email  VARCHAR(320)  NOT NULL,
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE ledger_sync_state (
    source           VARCHAR(20)   PRIMARY KEY,
    cursor_at        TIMESTAMPTZ   NOT NULL,
    cursor_id        BIGINT        NOT NULL,
    last_run_at      TIMESTAMPTZ,
    last_posted      INT           NOT NULL DEFAULT 0
);
INSERT INTO ledger_sync_state (source, cursor_at, cursor_id) VALUES
    ('PAYMENTS', '1970-01-01T00:00:00Z', 0),
    ('REFUNDS', '1970-01-01T00:00:00Z', 0),
    ('PAYOUT_ITEMS', '1970-01-01T00:00:00Z', 0);

CREATE INDEX IF NOT EXISTS ix_refunds_ledger_scan ON refunds (updated_at, id);
CREATE INDEX IF NOT EXISTS ix_payout_items_ledger_scan ON payout_items (updated_at, id);

-- ----------------------------------------------------------------------------- invariants

CREATE FUNCTION ledger_append_only() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP;
END;
$$;

CREATE TRIGGER trg_ledger_entries_no_change BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_append_only();
CREATE TRIGGER trg_ledger_entries_no_truncate BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_append_only();
CREATE TRIGGER trg_ledger_lines_no_change BEFORE UPDATE OR DELETE ON ledger_lines
    FOR EACH ROW EXECUTE FUNCTION ledger_append_only();
CREATE TRIGGER trg_ledger_lines_no_truncate BEFORE TRUNCATE ON ledger_lines
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_append_only();

-- An entry must not be dated inside a locked period.
CREATE FUNCTION ledger_entry_period_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    lock_date DATE;
BEGIN
    SELECT locked_through INTO lock_date FROM ledger_period_locks WHERE organization_id = NEW.organization_id;
    IF lock_date IS NOT NULL AND (NEW.effective_at AT TIME ZONE 'UTC')::DATE <= lock_date THEN
        RAISE EXCEPTION 'ledger period is locked through %: entry dated % refused', lock_date, NEW.effective_at
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_ledger_entries_period BEFORE INSERT ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_entry_period_guard();

-- Lines must belong to the entry's organisation, and the entry must balance per currency at commit.
CREATE FUNCTION ledger_lines_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    line_count INT;
    unbalanced TEXT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM ledger_entries e WHERE e.id = NEW.entry_id
                                                   AND e.organization_id = NEW.organization_id)
       OR NOT EXISTS (SELECT 1 FROM ledger_accounts a WHERE a.id = NEW.account_id
                                                       AND a.organization_id = NEW.organization_id) THEN
        RAISE EXCEPTION 'ledger line % mixes organisations', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    SELECT count(*) INTO line_count FROM ledger_lines WHERE entry_id = NEW.entry_id;
    IF line_count < 2 THEN
        RAISE EXCEPTION 'ledger entry % needs at least two lines', NEW.entry_id USING ERRCODE = 'check_violation';
    END IF;
    SELECT string_agg(currency, ', ') INTO unbalanced FROM (
        SELECT currency FROM ledger_lines WHERE entry_id = NEW.entry_id
        GROUP BY currency HAVING sum(debit) <> sum(credit)) u;
    IF unbalanced IS NOT NULL THEN
        RAISE EXCEPTION 'ledger entry % does not balance in %', NEW.entry_id, unbalanced
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER trg_ledger_lines_balanced AFTER INSERT ON ledger_lines
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_lines_guard();

-- ----------------------------------------------------------------------------- tenant isolation

ALTER TABLE ledger_accounts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ledger_accounts USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE ledger_entries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ledger_entries USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE ledger_lines ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ledger_lines USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE ledger_period_locks ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ledger_period_locks USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
