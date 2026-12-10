import { cookies, headers } from "next/headers";
import { getRequestConfig } from "next-intl/server";
import { DEFAULT_LOCALE, LOCALE_COOKIE, NAMESPACES, isLocale, type Locale } from "./config";

/**
 * Locale without a URL prefix: the po_locale cookie (set from the user's saved preference
 * after sign-in, or by the language switcher), else the browser's Accept-Language.
 */
async function resolveLocale(): Promise<Locale> {
  const fromCookie = (await cookies()).get(LOCALE_COOKIE)?.value;
  if (isLocale(fromCookie)) return fromCookie;
  const accept = (await headers()).get("accept-language") ?? "";
  return /^\s*ar\b/i.test(accept) ? "ar" : DEFAULT_LOCALE;
}

export default getRequestConfig(async () => {
  const locale = await resolveLocale();
  const entries = await Promise.all(
    NAMESPACES.map(async (ns) => [ns, (await import(`../messages/${locale}/${ns}.json`)).default] as const),
  );
  return {
    locale,
    messages: Object.fromEntries(entries),
    // Stored data is UTC; the console converts to the organisation's zone in its own formatters.
    timeZone: "Asia/Riyadh",
  };
});
