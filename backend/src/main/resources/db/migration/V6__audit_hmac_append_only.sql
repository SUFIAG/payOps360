-- Audit trail hardening (roadmap Phase 2).
-- 1. New rows are sealed with HMAC-SHA256 under a key held outside the database.
--    Rows written before this migration keep their plain SHA-256 hash and stay verifiable.
-- 2. The table becomes append-only at the database level: UPDATE, DELETE and TRUNCATE are
--    refused by triggers, and INSERT must use the keyed algorithm (no downgrade).
--    The application role cannot bypass these triggers unless it owns the table; the API
--    runs with a non-owner role (see V9 and AppRoleProvisioner).

ALTER TABLE audit_logs
    ADD COLUMN hash_algorithm VARCHAR(20) NOT NULL DEFAULT 'SHA-256',
    ADD COLUMN key_id         VARCHAR(40);

-- Existing rows are SHA-256; every new row states its algorithm explicitly.
ALTER TABLE audit_logs ALTER COLUMN hash_algorithm DROP DEFAULT;

ALTER TABLE audit_logs
    ADD CONSTRAINT ck_audit_algorithm CHECK (hash_algorithm IN ('SHA-256', 'HMAC-SHA256')),
    ADD CONSTRAINT ck_audit_hmac_key CHECK (hash_algorithm <> 'HMAC-SHA256' OR key_id IS NOT NULL);

CREATE INDEX ix_audit_org_id ON audit_logs (organization_id, id);

CREATE FUNCTION audit_logs_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.hash_algorithm IS DISTINCT FROM 'HMAC-SHA256' THEN
            RAISE EXCEPTION 'audit_logs: new rows must be sealed with HMAC-SHA256'
                USING ERRCODE = 'check_violation';
        END IF;
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'audit_logs is append-only: % is not allowed', TG_OP
        USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER trg_audit_logs_insert
    BEFORE INSERT ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION audit_logs_guard();

CREATE TRIGGER trg_audit_logs_no_change
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION audit_logs_guard();

CREATE TRIGGER trg_audit_logs_no_truncate
    BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION audit_logs_guard();

REVOKE UPDATE, DELETE, TRUNCATE ON audit_logs FROM PUBLIC;
