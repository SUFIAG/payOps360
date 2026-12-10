"use client";

import { useTranslations } from "next-intl";
import { ApiRequestError, errorMessage } from "@/lib/api/client";
import { useRegion } from "@/lib/region";
import { formatNumber } from "@/lib/utils";
import { Badge, type Tone } from "@/components/ui/primitives";
import type {
  DayOfWeek, MonthName, ScheduleFrequency, ScheduleRule, ScheduleRunStatus, ScheduleStatus,
} from "@/types/api";

export const SCHEDULE_STATUSES: ScheduleStatus[] = ["ACTIVE", "PAUSED", "COMPLETED", "CANCELLED"];
export const FREQUENCIES: ScheduleFrequency[] = ["ONCE", "DAILY", "WEEKLY", "MONTHLY", "YEARLY"];
export const WEEKDAYS: DayOfWeek[] = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"];
export const MONTHS: MonthName[] = [
  "JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY", "JUNE", "JULY", "AUGUST", "SEPTEMBER", "OCTOBER", "NOVEMBER", "DECEMBER",
];

const statusTone: Record<ScheduleStatus, Tone> = { ACTIVE: "green", PAUSED: "amber", COMPLETED: "blue", CANCELLED: "gray" };
export function ScheduleStatusBadge({ status }: { status: ScheduleStatus }) {
  const t = useTranslations("schedules.status");
  return <Badge tone={statusTone[status]} dot>{t(status)}</Badge>;
}

const runTone: Record<ScheduleRunStatus, Tone> = { PENDING: "blue", SUCCEEDED: "green", FAILED: "red", SKIPPED: "gray" };
export function RunStatusBadge({ status }: { status: ScheduleRunStatus }) {
  const t = useTranslations("schedules.runStatus");
  return <Badge tone={runTone[status]} dot>{t(status)}</Badge>;
}

/**
 * Weekday and month names for a Gregorian rule. The rule is always Gregorian, so the user's
 * Hijri preference must not turn "March" into a Hijri month name here.
 */
function gregorianLocale() {
  return useRegion.getState().locale === "ar" ? "ar-SA-u-ca-gregory-nu-latn" : "en-GB";
}

export function weekdayName(day: DayOfWeek) {
  // 1 January 2024 was a Monday.
  const date = new Date(Date.UTC(2024, 0, 1 + WEEKDAYS.indexOf(day)));
  return new Intl.DateTimeFormat(gregorianLocale(), { weekday: "long", timeZone: "UTC" }).format(date);
}

export function monthName(month: MonthName) {
  const date = new Date(Date.UTC(2024, MONTHS.indexOf(month), 1));
  return new Intl.DateTimeFormat(gregorianLocale(), { month: "long", timeZone: "UTC" }).format(date);
}

/** A rule's calendar date (YYYY-MM-DD) as a Gregorian date in the user's language. */
export function ruleDate(value?: string | null) {
  if (!value) return "—";
  const [y, m, d] = value.split("-").map(Number);
  return new Intl.DateTimeFormat(gregorianLocale(), { dateStyle: "medium", timeZone: "UTC" }).format(new Date(Date.UTC(y, m - 1, d)));
}

/** "Monthly on day 31 at 09:00 until 1 Jun 2027 (12 payments)" in the user's language. */
export function useRuleSummary() {
  const t = useTranslations("schedules.summary");
  return (rule: ScheduleRule, maxOccurrences?: number | null) => {
    const time = rule.timeOfDay.slice(0, 5);
    let text: string;
    switch (rule.frequency) {
      case "ONCE": text = t("ONCE", { date: ruleDate(rule.startDate), time }); break;
      case "DAILY": text = t("DAILY", { time }); break;
      case "WEEKLY": text = t("WEEKLY", { weekday: rule.dayOfWeek ? weekdayName(rule.dayOfWeek) : "—", time }); break;
      case "MONTHLY": text = t("MONTHLY", { day: formatNumber(rule.dayOfMonth ?? 1), time }); break;
      case "YEARLY":
        text = t("YEARLY", { day: formatNumber(rule.dayOfMonth ?? 1), month: rule.monthOfYear ? monthName(rule.monthOfYear) : "—", time });
        break;
    }
    if (rule.frequency !== "ONCE" && rule.endDate) text += ` ${t("until", { date: ruleDate(rule.endDate) })}`;
    if (rule.frequency !== "ONCE" && maxOccurrences) text += ` (${t("times", { count: maxOccurrences })})`;
    return text;
  };
}

/** Error text for schedule calls: this feature's own translations first, then the shared ones. */
export function useScheduleError() {
  const t = useTranslations("schedules.errors");
  return (error: unknown) => {
    const code = error instanceof ApiRequestError ? error.error.code : undefined;
    return code && t.has(code) ? t(code) : errorMessage(error);
  };
}
