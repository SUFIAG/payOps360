import { api } from "./client";
import type { AuthResponse, IssuedScimToken, SamlMetadataImport, SsoConnectionTest, SsoSettings, SsoSettingsInput } from "@/types/api";

/** Single sign-on for the sign-in pages (/api/v1/auth/sso). Paths under /auth/ carry the CSRF header. */
export const ssoAuthApi = {
  /**
   * Sets the HttpOnly po_sso cookie; the browser is then sent to authorizationUrl. The answer has the same shape
   * whether or not the domain uses SSO (an unknown domain is sent to the neutral /sso/continue page).
   */
  start: (email: string) => api<{ authorizationUrl: string }>("/auth/sso/start", { method: "POST", body: { email }, auth: false }),
  /** Answers exactly like password login. */
  callback: (code: string, state: string) => api<AuthResponse>("/auth/sso/callback", { method: "POST", body: { code, state }, auth: false }),
  /** SAML: redeems the one-time hand-off code the ACS redirected with (needs the po_sso cookie). Answers like password login. */
  samlComplete: (handoff: string) => api<AuthResponse>("/auth/sso/saml/complete", { method: "POST", body: { handoff }, auth: false }),
};

/** The organisation's OIDC or SAML set-up and SCIM token (/api/v1/organization/sso, SSO_MANAGE). */
export const ssoAdminApi = {
  get: () => api<SsoSettings>("/organization/sso"),
  update: (input: SsoSettingsInput) => api<SsoSettings>("/organization/sso", { method: "PUT", body: input }),
  /** Parses pasted or uploaded IdP metadata XML into the SAML fields; nothing is saved. */
  importSamlMetadata: (xml: string) => api<SamlMetadataImport>("/organization/sso/saml/metadata", { method: "POST", body: { xml } }),
  test: (issuer?: string) => api<SsoConnectionTest>("/organization/sso/test", { method: "POST", body: { issuer: issuer || null } }),
  issueScimToken: () => api<IssuedScimToken>("/organization/sso/scim-token", { method: "POST" }),
  revokeScimToken: () => api<void>("/organization/sso/scim-token", { method: "DELETE" }),
};
