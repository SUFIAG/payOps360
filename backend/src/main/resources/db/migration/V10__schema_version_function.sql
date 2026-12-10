-- Schema version for the API (roadmap Phase 3: separate migration task).
-- In AWS the API starts with Flyway disabled; a separate task migrates first. Before it
-- serves traffic, the API checks that the database is at least at the version its code
-- expects (SchemaVersionGuard). The runtime role has no access to flyway_schema_history
-- (V9), so it reads the version through this function, which exposes nothing else.

CREATE FUNCTION payops_schema_version() RETURNS TEXT
    LANGUAGE sql
    STABLE
    SECURITY DEFINER
    SET search_path = public, pg_temp AS
$$
SELECT version
FROM flyway_schema_history
WHERE success AND version IS NOT NULL
ORDER BY installed_rank DESC
LIMIT 1
$$;

REVOKE ALL ON FUNCTION payops_schema_version() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION payops_schema_version() TO payops_app;
