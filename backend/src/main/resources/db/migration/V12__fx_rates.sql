-- Daily indicative FX reference rates (units per 1 USD), used to aggregate multi-currency
-- volume on dashboards. Global reference data: no organization_id, no row-level security.
CREATE TABLE fx_rates (
    currency    CHAR(3)        NOT NULL,
    per_usd     NUMERIC(20, 8) NOT NULL CHECK (per_usd > 0),
    as_of       DATE           NOT NULL,
    source      VARCHAR(20)    NOT NULL,
    fetched_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (currency, as_of)
);

CREATE INDEX ix_fx_rates_as_of ON fx_rates (as_of DESC);
