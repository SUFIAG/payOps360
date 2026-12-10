-- Phase 5a: SAML 2.0 single sign-on next to OpenID Connect. An organisation uses one protocol at a time;
-- domain claims, enforcement, just-in-time provisioning and the default role are shared by both.

ALTER TABLE sso_configurations
    ADD COLUMN protocol              VARCHAR(10)   NOT NULL DEFAULT 'OIDC',
    ADD COLUMN saml_idp_entity_id    VARCHAR(500),
    ADD COLUMN saml_sso_url          VARCHAR(1000),
    -- PEM X.509 certificates the IdP signs with (public data). Two allow a certificate rollover.
    ADD COLUMN saml_idp_certificates TEXT[]        NOT NULL DEFAULT '{}';

-- The OIDC fields are only required while OIDC is the protocol (a switch to SAML keeps them for a switch back).
ALTER TABLE sso_configurations ALTER COLUMN issuer DROP NOT NULL;
ALTER TABLE sso_configurations ALTER COLUMN client_id DROP NOT NULL;
ALTER TABLE sso_configurations ALTER COLUMN client_secret_enc DROP NOT NULL;

ALTER TABLE sso_configurations
    ADD CONSTRAINT ck_sso_protocol CHECK (protocol IN ('OIDC', 'SAML')),
    ADD CONSTRAINT ck_sso_oidc_fields CHECK (protocol <> 'OIDC'
        OR (issuer IS NOT NULL AND client_id IS NOT NULL AND client_secret_enc IS NOT NULL)),
    ADD CONSTRAINT ck_sso_saml_fields CHECK (protocol <> 'SAML'
        OR (saml_idp_entity_id IS NOT NULL AND saml_sso_url IS NOT NULL
            AND cardinality(saml_idp_certificates) BETWEEN 1 AND 2));

-- SAML sign-ins share the in-flight state table. The AuthnRequest ID is matched against the
-- response's InResponseTo; after the ACS has verified the assertion, a one-time hand-off code
-- (hash only, two minutes) lets the console finish the sign-in with the browser binding cookie.
ALTER TABLE sso_login_states
    ADD COLUMN protocol            VARCHAR(10)  NOT NULL DEFAULT 'OIDC',
    ADD COLUMN saml_request_id     VARCHAR(80),
    ADD COLUMN handoff_hash        VARCHAR(64),
    ADD COLUMN handoff_expires_at  TIMESTAMPTZ,
    ADD COLUMN handoff_consumed_at TIMESTAMPTZ,
    ADD COLUMN federated_email     VARCHAR(320),
    ADD COLUMN federated_name      VARCHAR(200),
    ADD CONSTRAINT ck_sso_login_states_protocol CHECK (protocol IN ('OIDC', 'SAML'));
ALTER TABLE sso_login_states ALTER COLUMN nonce DROP NOT NULL;
ALTER TABLE sso_login_states ALTER COLUMN code_verifier_enc DROP NOT NULL;
CREATE UNIQUE INDEX ux_sso_login_states_saml_request ON sso_login_states (saml_request_id)
    WHERE saml_request_id IS NOT NULL;
CREATE UNIQUE INDEX ux_sso_login_states_handoff ON sso_login_states (handoff_hash) WHERE handoff_hash IS NOT NULL;

-- One-time use of SAML assertion IDs: an assertion is accepted at most once until it expires.
CREATE TABLE saml_assertion_ids (
    organization_id BIGINT       NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    assertion_id    VARCHAR(256) NOT NULL,
    expires_at      TIMESTAMPTZ  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id, assertion_id)
);
CREATE INDEX ix_saml_assertion_ids_expiry ON saml_assertion_ids (expires_at);

ALTER TABLE saml_assertion_ids ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON saml_assertion_ids USING (payops_tenant_visible(organization_id))
    WITH CHECK (payops_tenant_visible(organization_id));
