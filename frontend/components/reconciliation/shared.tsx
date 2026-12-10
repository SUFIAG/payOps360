"use client";

import { useTranslations } from "next-intl";
import { Badge, type Tone } from "@/components/ui/primitives";
import { humanize } from "@/lib/utils";
import type { BatchStatus, ReconExceptionStatus, ReconExceptionType, ResolutionReason } from "@/types/api";

export const EXCEPTION_TYPE_TONE: Record<ReconExceptionType, Tone> = {
  AMOUNT_MISMATCH: "amber",
  MISSING_IN_SETTLEMENT: "red",
  MISSING_IN_LEDGER: "blue",
  DUPLICATE: "red",
  FEE_OVERCHARGE: "brass",
};
export const EXCEPTION_TYPES = Object.keys(EXCEPTION_TYPE_TONE) as ReconExceptionType[];

export const EXCEPTION_STATUSES: ReconExceptionStatus[] = ["OPEN", "INVESTIGATING", "RESOLVED", "WRITTEN_OFF"];
const STATUS_TONE: Record<ReconExceptionStatus, Tone> = { OPEN: "red", INVESTIGATING: "amber", RESOLVED: "jade", WRITTEN_OFF: "ink" };
const BATCH_TONE: Record<BatchStatus, Tone> = { RECEIVED: "blue", MATCHING: "amber", COMPLETED: "jade", FAILED: "red" };

/** Reasons offered when resolving (MANUAL_MATCH is set by the manual-match action only). */
export const RESOLUTION_REASONS: ResolutionReason[] = [
  "PROVIDER_CORRECTED", "LEDGER_CORRECTED", "TIMING_DIFFERENCE", "SETTLED_LATER", "REFUND_RECOVERED", "FALSE_POSITIVE", "OTHER",
];

/**
 * Translated label of a reconciliation enum value, from reconciliation.<group>.<VALUE>,
 * with the humanised value as fallback. Groups: types, typeHints, statuses, batchStatuses,
 * reasons, lineTypes, matchStatuses, matchMethods, confidence.
 */
export function useReconLabel() {
  const t = useTranslations("reconciliation");
  return (group: string, value?: string | null) => {
    if (!value) return "";
    const key = `${group}.${value}`;
    return t.has(key) ? t(key) : humanize(value);
  };
}

/** Compact age ("< 1h", "5h", "3d") in the current locale. */
export function useAgeLabel() {
  const t = useTranslations("reconciliation.age");
  return (hours: number) => {
    if (hours < 1) return t("lessThanHour");
    if (hours < 48) return t("hours", { count: hours });
    return t("days", { count: Math.floor(hours / 24) });
  };
}

export function ExceptionTypeBadge({ type }: { type: ReconExceptionType }) {
  const label = useReconLabel();
  return <Badge tone={EXCEPTION_TYPE_TONE[type] ?? "gray"}>{label("types", type)}</Badge>;
}

export function ExceptionStatusBadge({ status }: { status: ReconExceptionStatus }) {
  const label = useReconLabel();
  return <Badge tone={STATUS_TONE[status] ?? "gray"} dot>{label("statuses", status)}</Badge>;
}

export function BatchStatusBadge({ status }: { status: BatchStatus }) {
  const label = useReconLabel();
  return <Badge tone={BATCH_TONE[status] ?? "gray"} dot>{label("batchStatuses", status)}</Badge>;
}

export function isActive(status: BatchStatus) {
  return status === "RECEIVED" || status === "MATCHING";
}
