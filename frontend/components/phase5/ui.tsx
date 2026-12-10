"use client";

import type { ReactNode } from "react";
import { useTranslations } from "next-intl";
import { Inbox } from "lucide-react";
import { humanize } from "@/lib/utils";
import { Badge, Empty, Label, Skeleton, type Tone } from "@/components/ui/primitives";

/** Translated enum value: `<namespace>.enum.<VALUE>` when present, else the value humanised. */
export function useEnumLabel(namespace: string) {
  const t = useTranslations(namespace);
  return (value?: string | null) => (!value ? "—" : t.has(`enum.${value}`) ? t(`enum.${value}`) : humanize(value));
}

const TONES: Record<string, Tone> = {
  ACTIVE: "green", COMPLETED: "green", SUCCEEDED: "green", APPROVED: "green", CLEAR: "green", CLEARED: "green", OPERATIONAL: "green", ALLOW: "green", RESOLVED: "green",
  PENDING: "blue", PENDING_APPROVAL: "amber", PROCESSING: "blue", RETRY: "amber", SUBMITTED: "blue", DRAFT: "gray", OPEN: "blue", INVESTIGATING: "amber", IDENTIFIED: "amber", MONITORING: "blue",
  SCHEDULED: "blue", IN_PROGRESS: "amber", REVIEW: "amber", SHADOW: "ink", PENDING_REVIEW: "amber", DEGRADED: "amber", ESCALATED: "red", REPORTED: "brass",
  PARTIALLY_FAILED: "amber", FAILED: "red", REJECTED: "red", DECLINED: "red", BLOCKED: "red", BLOCK: "red", PARTIAL_OUTAGE: "red", MAJOR_OUTAGE: "red",
  CANCELLED: "gray", CLOSED_FALSE_POSITIVE: "gray", NOT_SCREENED: "gray", HIGH: "red", MEDIUM: "amber", LOW: "blue", CRITICAL: "red",
};

export function EnumBadge({ ns, value }: { ns: string; value?: string | null }) {
  const label = useEnumLabel(ns);
  return <Badge tone={TONES[value ?? ""] ?? "gray"} dot>{label(value)}</Badge>;
}

export interface Column<T> { key: string; header: string; cell: (row: T) => ReactNode; end?: boolean }

export function DataTable<T>({ caption, columns, rows, loading, rowKey, emptyTitle, emptyHint }: {
  caption: string; columns: Column<T>[]; rows?: T[]; loading?: boolean; rowKey: (row: T) => string | number; emptyTitle: string; emptyHint?: string;
}) {
  if (loading) return <div className="space-y-2 p-5">{Array.from({ length: 5 }, (_, i) => <Skeleton key={i} className="h-9 w-full" />)}</div>;
  if (!rows?.length) return <Empty icon={<Inbox className="h-6 w-6" aria-hidden />} title={emptyTitle} hint={emptyHint} />;
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[720px] text-sm">
        <caption className="sr-only">{caption}</caption>
        <thead>
          <tr className="border-b border-border text-xs uppercase tracking-wider text-muted">
            {columns.map((c) => <th key={c.key} scope="col" className={`px-4 py-3 font-medium ${c.end ? "text-end" : "text-start"}`}>{c.header}</th>)}
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={rowKey(r)} className="border-b border-border/60 transition-colors hover:bg-surface-2/60">
              {columns.map((c) => <td key={c.key} className={`px-4 py-2.5 align-top ${c.end ? "text-end tabular-nums" : ""}`}>{c.cell(r)}</td>)}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function Field({ label, htmlFor, children, hint }: { label: string; htmlFor: string; children: ReactNode; hint?: string }) {
  return (
    <div className="space-y-1.5">
      <Label htmlFor={htmlFor}>{label}</Label>
      {children}
      {hint && <p className="text-xs text-muted">{hint}</p>}
    </div>
  );
}

export function Kpi({ label, value }: { label: string; value: ReactNode }) {
  return (
    <div className="rounded-xl border border-border bg-surface p-4">
      <p className="text-xs uppercase tracking-wider text-muted">{label}</p>
      <p className="mt-1 text-2xl font-semibold tabular-nums">{value}</p>
    </div>
  );
}

export function DetailList({ items }: { items: [string, ReactNode][] }) {
  return (
    <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2 lg:grid-cols-3">
      {items.map(([k, v]) => (
        <div key={k}><dt className="text-xs text-muted">{k}</dt><dd className="mt-0.5 text-sm font-medium">{v ?? "—"}</dd></div>
      ))}
    </dl>
  );
}
