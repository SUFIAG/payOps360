-- Least-privilege runtime role and PostgreSQL row-level security (roadmap Phase 2).
--
-- 1. payops_app: the role the API connects with (through a LOGIN member, see
--    AppRoleProvisioner). It owns nothing, so it cannot run DDL, disable triggers or
--    bypass row-level security. Flyway migrations keep running as the schema owner.
-- 2. Row-level security on tenant tables, as defence in depth behind the application's
--    own organisation filters. Each connection carries the caller's organisation in the
--    payops.org_id setting (TenantAwareDataSource). Background jobs, which work across
--    tenants, set payops.bypass_rls = on. A connection with neither sees no tenant rows.
--    The schema owner (migrations) is not subject to these policies.

DO
$$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'payops_app') THEN
        CREATE ROLE payops_app NOLOGIN;
    END IF;
END;
$$;

GRANT USAGE ON SCHEMA public TO payops_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO payops_app;
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO payops_app;
-- Tables and sequences created by later migrations (run by this same owner).
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO payops_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO payops_app;

-- The audit trail is append-only for the application as well (the triggers of V6 also refuse it).
REVOKE UPDATE, DELETE, TRUNCATE ON audit_logs FROM payops_app;
-- Migration bookkeeping is not the application's business.
REVOKE ALL ON flyway_schema_history FROM payops_app;

-- ---------------------------------------------------------------------------- partitions
-- The runtime role does not own the partitioned tables, so partition upkeep runs through
-- SECURITY DEFINER functions that only accept the expected tables and names.

CREATE OR REPLACE FUNCTION payops_create_month_partition(parent_table TEXT, month_start DATE) RETURNS TEXT
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp AS
$$
DECLARE
    first_day DATE := date_trunc('month', month_start)::DATE;
    partition TEXT := format('%s_y%sm%s', parent_table, to_char(first_day, 'YYYY'), to_char(first_day, 'MM'));
BEGIN
    IF parent_table NOT IN ('payment_events', 'provider_health_snapshots', 'login_attempts', 'ai_interactions') THEN
        RAISE EXCEPTION 'not a partitioned table: %', parent_table;
    END IF;
    IF to_regclass(partition) IS NULL THEN
        EXECUTE format('CREATE TABLE %I PARTITION OF %I FOR VALUES FROM (%L) TO (%L)',
                       partition, parent_table, first_day, (first_day + INTERVAL '1 month')::DATE);
    END IF;
    RETURN partition;
END;
$$;

CREATE FUNCTION payops_drop_month_partition(parent_table TEXT, partition TEXT) RETURNS VOID
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp AS
$$
BEGIN
    IF parent_table NOT IN ('payment_events', 'provider_health_snapshots', 'login_attempts', 'ai_interactions')
        OR partition !~ ('^' || parent_table || '_y[0-9]{4}m[0-9]{2}$')
        OR NOT EXISTS (SELECT 1 FROM pg_inherits i
                       JOIN pg_class c ON c.oid = i.inhrelid
                       JOIN pg_class p ON p.oid = i.inhparent
                       WHERE p.relname = parent_table AND c.relname = partition) THEN
        RAISE EXCEPTION 'not a monthly partition of %: %', parent_table, partition;
    END IF;
    EXECUTE format('DROP TABLE %I', partition);
END;
$$;

REVOKE ALL ON FUNCTION payops_create_month_partition(TEXT, DATE) FROM PUBLIC;
REVOKE ALL ON FUNCTION payops_drop_month_partition(TEXT, TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION payops_create_month_partition(TEXT, DATE) TO payops_app;
GRANT EXECUTE ON FUNCTION payops_drop_month_partition(TEXT, TEXT) TO payops_app;

-- ---------------------------------------------------------------------- row-level security

-- Inlined by the planner, so "organization_id = <constant>" can still use indexes.
CREATE FUNCTION payops_tenant_visible(row_organization_id BIGINT) RETURNS BOOLEAN
    LANGUAGE sql
    STABLE
    PARALLEL SAFE AS
$$
SELECT current_setting('payops.bypass_rls', true) = 'on'
    OR row_organization_id = nullif(current_setting('payops.org_id', true), '')::BIGINT
$$;

DO
$$
DECLARE
    t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY[
        'providers', 'payments', 'alerts', 'incidents', 'incident_sla_policies', 'incident_postmortems',
        'ai_interactions', 'audit_logs',
        'notification_channels', 'notification_rules', 'notification_deliveries',
        'escalation_policies', 'escalation_progress',
        'settlement_mapping_profiles', 'provider_fee_schedules', 'settlement_batches', 'settlement_lines',
        'reconciliation_exceptions', 'recon_jobs']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (payops_tenant_visible(organization_id)) '
                       || 'WITH CHECK (payops_tenant_visible(organization_id))', t);
    END LOOP;
END;
$$;
