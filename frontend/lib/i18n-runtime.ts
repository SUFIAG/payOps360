/**
 * Bridge between next-intl (React context) and plain functions such as errorMessage()
 * that run outside components. I18nBridge registers the translator once per render tree.
 */
type Translator = { has: (key: string) => boolean; t: (key: string) => string };

let errors: Translator | null = null;
let common: Translator | null = null;

export function registerTranslators(next: { errors: Translator; common: Translator }) {
  errors = next.errors;
  common = next.common;
}

/** Translated message for a backend error code, or null when there is none. */
export function translateErrorCode(code: string | undefined): string | null {
  if (!code || !errors || !errors.has(code)) return null;
  return errors.t(code);
}

export function translateCommon(key: string, fallback: string): string {
  return common && common.has(key) ? common.t(key) : fallback;
}
