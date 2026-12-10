-- Phase 4: OpenID Connect single sign-on per organisation and SCIM 2.0 provisioning.

-- One OIDC set-up per organisation. The client secret is AES-GCM encrypted by the application.
CREATE TABLE sso_configurations (
    organization_id   BIGINT       PRIMARY KEY REFERENCES organizations (id) ON DELETE CASCADE,
    issuer            VARCHAR(500) NOT NULL,
    client_id         VARCHAR(255) NOT NULL,
    client_secret_enc TEXT         NOT NULL,
    email_domains     TEXT[]       NOT NULL DEFAULT '{}',
    enforced          BOOLEAN      NOT NULL DEFAULT FALSE,
    jit_provisioning  BOOLEAN      NOT NULL DEFAULT TRUE,
    default_role      VARCHAR(40)  NOT NULL DEFAULT 'ANALYST',
    active            BOOLEAN      NOT NULL DEFAULT TRUE,
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by        BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT ck_sso_domains_lower CHECK (email_domains::TEXT = lower(email_domains::TEXT))
);
-- Sign-in looks a configuration up by e-mail domain: "domain = ANY (email_domains)".
CREATE INDEX ix_sso_configurations_domains ON sso_configurations USING GIN (email_domains);

-- A domain routes to exactly one organisation. The primary key enforces that across tenants,
-- including rows that row-level security hides from the claiming organisation.
CREATE TABLE sso_domain_claims (
    domain          VARCHAR(253) PRIMARY KEY CHECK (domain = lower(domain)),
    organization_id BIGINT       NOT NULL REFERENCES organizations (id) ON DELETE CASCADE
);
CREATE INDEX ix_sso_domain_claims_org ON sso_domain_claims (organization_id);

-- In-flight sign-ins (10 minute lifetime, single use). Only hashes of state and browser binding are stored.
CREATE TABLE sso_login_states (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id   BIGINT      NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    state_hash        VARCHAR(64) NOT NULL UNIQUE,
    browser_hash      VARCHAR(64) NOT NULL,
    nonce             VARCHAR(128) NOT NULL,
    code_verifier_enc TEXT        NOT NULL,
    expires_at        TIMESTAMPTZ NOT NULL,
    consumed_at       TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_sso_login_states_expiry ON sso_login_states (expires_at);

-- SCIM bearer tokens (SHA-256 only). At most one unrevoked token per organisation.
CREATE TABLE scim_tokens (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id BIGINT      NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    token_sha256    VARCHAR(64) NOT NULL UNIQUE,
    created_by      BIGINT      REFERENCES users (id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used_at    TIMESTAMPTZ,
    revoked_at      TIMESTAMPTZ
);
CREATE UNIQUE INDEX ux_scim_tokens_active ON scim_tokens (organization_id) WHERE revoked_at IS NULL;

-- The identity provider's externalId of a provisioned user.
CREATE TABLE scim_user_links (
    user_id         BIGINT       PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    organization_id BIGINT       NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    external_id     VARCHAR(255) NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ux_scim_user_links_external UNIQUE (organization_id, external_id)
);

ALTER TABLE sso_configurations ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON sso_configurations USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE sso_domain_claims ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON sso_domain_claims USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE sso_login_states ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON sso_login_states USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE scim_tokens ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON scim_tokens USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
ALTER TABLE scim_user_links ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON scim_user_links USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
