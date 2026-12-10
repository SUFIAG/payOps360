import { clsx, type ClassValue } from "clsx";
import { twMerge } from "tailwind-merge";
import { formatDistanceToNowStrict } from "date-fns";
import { ar, enGB } from "date-fns/locale";
import { intlLocale, numberLocale, useRegion } from "./region";

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

/** Amount in its own currency. Pass no currency to use the organisation's base currency. */
export function formatMoney(value: number, currency?: string, compact = false) {
  return new Intl.NumberFormat(numberLocale(), {
    style: "currency",
    currency: currency ?? useRegion.getState().baseCurrency,
    notation: compact ? "compact" : "standard",
    maximumFractionDigits: compact ? 1 : 2,
  }).format(value);
}

/**
 * A USD aggregate from the API (fields named ...Usd) shown in the organisation's base
 * currency, converted at the indicative rate from /analytics/fx. Falls back to USD when no
 * rate is known.
 */
export function formatReporting(valueUsd: number, compact = false) {
  const { baseCurrency, usdRates } = useRegion.getState();
  const rate = usdRates[baseCurrency];
  return rate ? formatMoney(valueUsd * rate, baseCurrency, compact) : formatMoney(valueUsd, "USD", compact);
}

/** Converts a USD aggregate to the base currency (for chart axes). */
export function toReporting(valueUsd: number) {
  const { baseCurrency, usdRates } = useRegion.getState();
  const rate = usdRates[baseCurrency];
  return rate ? valueUsd * rate : valueUsd;
}

export function reportingCurrency() {
  const { baseCurrency, usdRates } = useRegion.getState();
  return usdRates[baseCurrency] ? baseCurrency : "USD";
}

/** Halalas (or other minor units) to a formatted amount. */
export function formatMinor(minor: number, currency: string) {
  return formatMoney(minor / 100, currency);
}

export function formatNumber(value: number, compact = false) {
  return new Intl.NumberFormat(numberLocale(), { notation: compact ? "compact" : "standard", maximumFractionDigits: 1 }).format(value);
}

export function formatPercent(value: number | undefined | null, digits = 1) {
  if (value === undefined || value === null) return "—";
  return new Intl.NumberFormat(numberLocale(), { minimumFractionDigits: digits, maximumFractionDigits: digits }).format(value) + "%";
}

/** Date and time in the organisation's time zone and the user's calendar. */
export function formatDateTime(value?: string) {
  if (!value) return "—";
  return new Intl.DateTimeFormat(intlLocale(), {
    dateStyle: "medium",
    timeStyle: "short",
    timeZone: useRegion.getState().timeZone,
  }).format(new Date(value));
}

export function formatDate(value?: string) {
  if (!value) return "—";
  return new Intl.DateTimeFormat(intlLocale(), { dateStyle: "medium", timeZone: useRegion.getState().timeZone }).format(new Date(value));
}

export function formatTime(value?: string | number | Date) {
  if (value === undefined || value === null || value === "") return "—";
  return new Intl.DateTimeFormat(intlLocale(), { timeStyle: "short", timeZone: useRegion.getState().timeZone }).format(new Date(value));
}

export function timeAgo(value?: string) {
  if (!value) return "—";
  const locale = useRegion.getState().locale === "ar" ? ar : enGB;
  return formatDistanceToNowStrict(new Date(value), { addSuffix: true, locale });
}

/** Regional-indicator flag emoji for an ISO-3166 alpha-2 code. */
export function flag(country?: string) {
  if (!country || !/^[A-Z]{2}$/.test(country)) return "🌐";
  return String.fromCodePoint(...[...country].map((c) => 0x1f1a5 + c.charCodeAt(0)));
}

/** Localised country name for an ISO-3166 alpha-2 code. */
export function countryName(country?: string) {
  if (!country) return "—";
  try {
    return new Intl.DisplayNames([useRegion.getState().locale], { type: "region" }).of(country) ?? country;
  } catch {
    return country;
  }
}

/** Fallback label for an enum value with no translation (prefer useEnumLabel). */
export function humanize(value?: string) {
  return value ? value.toLowerCase().replace(/_/g, " ").replace(/^\w/, (c) => c.toUpperCase()) : "";
}

/** Success rate of completed payments (backend sends raw counts). */
export function successRate(s: { succeeded: number; failed: number }) {
  const done = s.succeeded + s.failed;
  return done === 0 ? 0 : (s.succeeded * 100) / done;
}

export function change(value: number, previous?: number | null) {
  return previous === undefined || previous === null || previous === 0 ? undefined : ((value - previous) * 100) / Math.abs(previous);
}
