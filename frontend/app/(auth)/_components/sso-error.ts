import { ApiRequestError, errorMessage } from "@/lib/api/client";

/** sessionStorage key: where /sso/callback continues to, kept across the identity provider round trip. */
export const SSO_NEXT_KEY = "po_sso_next";

/** Translation keys (under auth.sso.errors) for the single sign-on failures the API reports. */
const BY_CODE: Record<string, string> = {
  SSO_NOT_CONFIGURED: "notConfigured",
  SSO_LOGIN_FAILED: "failed",
  ACCOUNT_DISABLED: "disabled",
};

/** User-facing message for a failed /auth/sso/start or /auth/sso/callback call. */
export function ssoErrorMessage(e: unknown, t: (key: string) => string): string {
  if (e instanceof ApiRequestError) {
    const key = BY_CODE[e.error.code];
    if (key) return t(`errors.${key}`);
    if (e.status === 404) return t("errors.notConfigured");
    if (e.status === 502) return t("errors.unreachable");
    if (e.status === 402) return t("errors.noSeat");
  }
  return errorMessage(e);
}
