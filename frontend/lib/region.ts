import { create } from "zustand";

export type DisplayCalendar = "GREGORIAN" | "HIJRI";

/**
 * Regional context of the signed-in user: language, organisation time zone and base
 * currency, the user's calendar, and indicative FX rates (units per 1 USD) used to show
 * USD aggregates in the base currency. Read by the formatters in lib/utils.ts.
 *
 * A language change reloads the page (see useSetLocale), so formatters can read this store
 * outside React without missing an update.
 */
export interface RegionState {
  locale: "en" | "ar";
  timeZone: string;
  calendar: DisplayCalendar;
  baseCurrency: string;
  usdRates: Record<string, number>;
  set: (patch: Partial<Omit<RegionState, "set">>) => void;
}

export const useRegion = create<RegionState>((set) => ({
  locale: typeof document !== "undefined" && document.documentElement.lang === "ar" ? "ar" : "en",
  timeZone: "Asia/Riyadh",
  calendar: "GREGORIAN",
  baseCurrency: "SAR",
  usdRates: { USD: 1, SAR: 3.75 },
  set: (patch) => set(patch),
}));

/**
 * BCP 47 tag for Intl. Arabic keeps Latin digits (ops teams read references, amounts and
 * codes side by side with English systems); the Hijri option switches the calendar only.
 */
export function intlLocale(state: Pick<RegionState, "locale" | "calendar"> = useRegion.getState()): string {
  const base = state.locale === "ar" ? "ar-SA" : "en-GB";
  const extensions = ["nu-latn", ...(state.calendar === "HIJRI" ? ["ca-islamic-umalqura"] : [])];
  return `${base}-u-${extensions.join("-")}`;
}

/** Locale for numbers and money (no calendar extension). */
export function numberLocale(): string {
  return useRegion.getState().locale === "ar" ? "ar-SA-u-nu-latn" : "en-US";
}
