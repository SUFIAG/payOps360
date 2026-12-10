-- Monthly range partitioning of the append-only time-series tables (roadmap Phase 2).
-- Old months are removed by dropping a partition (instant, no bloat, no long DELETE);
-- see DataRetentionJob. Future months are created ahead by the same job.
--
-- Converted: payment_events, provider_health_snapshots, login_attempts, ai_interactions.
-- Not converted:
--   payments      - referenced by settlement_lines and reconciliation_exceptions; partitioning
--                   would force composite foreign keys. Retention uses batched deletes instead.
--   audit_logs    - compliance record, never purged by the application; partition DDL would
--                   also sidestep the append-only triggers.
--
-- Partitioned tables keep the id column but use an explicit sequence (identity columns on
-- partitioned tables need PostgreSQL 17; RDS runs 16). The primary key must include the
-- partition column, so it becomes (id, <time column>).

-- Creates the monthly partition of parent_table that contains month_start (idempotent).
CREATE FUNCTION payops_create_month_partition(parent_table TEXT, month_start DATE) RETURNS TEXT
    LANGUAGE plpgsql AS
$$
DECLARE
    first_day DATE := date_trunc('month', month_start)::DATE;
    partition TEXT := format('%s_y%sm%s', parent_table, to_char(first_day, 'YYYY'), to_char(first_day, 'MM'));
BEGIN
    IF to_regclass(partition) IS NULL THEN
        EXECUTE format('CREATE TABLE %I PARTITION OF %I FOR VALUES FROM (%L) TO (%L)',
                       partition, parent_table, first_day, (first_day + INTERVAL '1 month')::DATE);
    END IF;
    RETURN partition;
END;
$$;

-- Rebuilds table_name as a partitioned copy, moving its rows and keeping its id sequence.
CREATE FUNCTION payops_partition_by_month(table_name TEXT, time_column TEXT) RETURNS VOID
    LANGUAGE plpgsql AS
$$
DECLARE
    legacy      TEXT := table_name || '_legacy';
    seq         TEXT := table_name || '_id_seq';
    first_month DATE;
    next_id     BIGINT;
    m           DATE;
BEGIN
    EXECUTE format('ALTER TABLE %I RENAME TO %I', table_name, legacy);
    -- Free the names the new table needs: the primary key index and the identity sequence.
    EXECUTE format('ALTER TABLE %I RENAME CONSTRAINT %I TO %I', legacy, table_name || '_pkey', legacy || '_pkey');
    EXECUTE format('ALTER TABLE %I ALTER COLUMN id DROP IDENTITY IF EXISTS', legacy);
    -- Same columns, defaults, NOT NULL and CHECK constraints; indexes are recreated by the caller.
    EXECUTE format('CREATE TABLE %I (LIKE %I INCLUDING DEFAULTS INCLUDING CONSTRAINTS) PARTITION BY RANGE (%I)',
                   table_name, legacy, time_column);
    EXECUTE format('SELECT coalesce(max(id), 0) + 1 FROM %I', legacy) INTO next_id;
    EXECUTE format('CREATE SEQUENCE %I START WITH %s OWNED BY %I.id', seq, next_id, table_name);
    EXECUTE format('ALTER TABLE %I ALTER COLUMN id SET DEFAULT nextval(%L)', table_name, seq);
    EXECUTE format('ALTER TABLE %I ADD PRIMARY KEY (id, %I)', table_name, time_column);

    EXECUTE format('SELECT date_trunc(''month'', min(%I))::DATE FROM %I', time_column, legacy) INTO first_month;
    m := least(coalesce(first_month, current_date), current_date);
    WHILE m <= (date_trunc('month', current_date) + INTERVAL '3 months')::DATE LOOP
        PERFORM payops_create_month_partition(table_name, m);
        m := (m + INTERVAL '1 month')::DATE;
    END LOOP;
    -- Safety net for rows outside every month partition; the retention job alerts if it fills.
    EXECUTE format('CREATE TABLE %I PARTITION OF %I DEFAULT', table_name || '_default', table_name);

    EXECUTE format('INSERT INTO %I SELECT * FROM %I', table_name, legacy);
    EXECUTE format('DROP TABLE %I', legacy);
END;
$$;

-- payment_events --------------------------------------------------------------
SELECT payops_partition_by_month('payment_events', 'occurred_at');
ALTER TABLE payment_events
    ADD CONSTRAINT fk_payment_events_payment FOREIGN KEY (payment_id) REFERENCES payments (id) ON DELETE CASCADE;
CREATE INDEX ix_payment_events_payment ON payment_events (payment_id, occurred_at);

-- provider_health_snapshots ---------------------------------------------------
SELECT payops_partition_by_month('provider_health_snapshots', 'created_at');
ALTER TABLE provider_health_snapshots
    ADD CONSTRAINT fk_health_provider FOREIGN KEY (provider_id) REFERENCES providers (id) ON DELETE CASCADE;
CREATE INDEX ix_health_provider_time ON provider_health_snapshots (provider_id, window_end DESC);

-- login_attempts --------------------------------------------------------------
SELECT payops_partition_by_month('login_attempts', 'attempted_at');
CREATE INDEX ix_login_attempts_email ON login_attempts (lower(email), attempted_at DESC);
CREATE INDEX ix_login_attempts_ip ON login_attempts (ip_address, attempted_at DESC);

-- ai_interactions -------------------------------------------------------------
SELECT payops_partition_by_month('ai_interactions', 'created_at');
ALTER TABLE ai_interactions
    ADD CONSTRAINT fk_ai_interactions_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
CREATE INDEX ix_ai_interactions_org ON ai_interactions (organization_id, created_at DESC);

DROP FUNCTION payops_partition_by_month(TEXT, TEXT);
