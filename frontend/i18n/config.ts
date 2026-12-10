/** Languages the console ships. Arabic renders right-to-left. */
export const LOCALES = ["en", "ar"] as const;
export type Locale = (typeof LOCALES)[number];
export const DEFAULT_LOCALE: Locale = "en";
/** Readable by the server (rendering) and the client (switcher). Not sensitive. */
export const LOCALE_COOKIE = "po_locale";

/**
 * Message namespaces: one JSON file per namespace and locale under messages/<locale>/.
 * Keep the key sets of en and ar identical (checked by scripts/check-messages.mjs).
 */
export const NAMESPACES = [
  "common", "shell", "errors", "auth", "dashboard", "analytics", "copilot", "payments", "providers",
  "alerts", "incidents", "reconciliation", "notifications", "admin", "security", "preferences", "billing",
  "refunds", "disputes", "sso",
  "connectors", "screening",
  "payouts", "schedules", "routing", "fraud", "aml", "ops", "ledger", "kyc", "invoices", "developer",
] as const;

export function isLocale(value: unknown): value is Locale {
  return typeof value === "string" && (LOCALES as readonly string[]).includes(value);
}

export function directionOf(locale: string): "rtl" | "ltr" {
  return locale === "ar" ? "rtl" : "ltr";
}
