"use client";

import { LOCALE_COOKIE, type Locale } from "@/i18n/config";
import { accountApi, fxApi } from "@/lib/api/endpoints";
import { useRegion } from "@/lib/region";
import type { DisplayCalendar, RegionalProfile } from "@/types/api";

const ONE_YEAR = 60 * 60 * 24 * 365;

/** Writes the locale cookie the server renders with. A preference, not a secret. */
export function writeLocaleCookie(locale: Locale) {
  const secure = location.protocol === "https:" ? "; Secure" : "";
  document.cookie = `${LOCALE_COOKIE}=${locale}; Path=/; Max-Age=${ONE_YEAR}; SameSite=Lax${secure}`;
}

/**
 * Applies the signed-in user's regional profile. When the saved language differs from the
 * one this page was rendered in, updates the cookie and reloads once (returns true).
 */
export function applyProfile(profile: RegionalProfile): boolean {
  useRegion.getState().set({
    timeZone: profile.timeZone,
    calendar: profile.calendar,
    baseCurrency: profile.baseCurrency,
    locale: profile.effectiveLocale,
  });
  if (document.documentElement.lang !== profile.effectiveLocale) {
    writeLocaleCookie(profile.effectiveLocale);
    location.reload();
    return true;
  }
  return false;
}

/** Loads indicative FX rates for showing USD aggregates in the base currency. */
export async function loadFxRates() {
  try {
    const table = await fxApi.table();
    useRegion.getState().set({ usdRates: table.rates });
  } catch {
    // Keep the defaults: amounts fall back to USD when no rate is known.
  }
}

/** Saves language and calendar for the signed-in user, then re-renders in the new language. */
export async function savePreferences(locale: Locale | null, calendar: DisplayCalendar) {
  const profile = await accountApi.updatePreferences(locale, calendar);
  writeLocaleCookie(profile.effectiveLocale);
  location.reload();
}

/** Language switch on pages without a session (sign-in, sign-up): cookie only. */
export function switchAnonymousLocale(locale: Locale) {
  writeLocaleCookie(locale);
  location.reload();
}
