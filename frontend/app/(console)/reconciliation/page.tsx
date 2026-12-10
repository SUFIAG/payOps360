"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { AlertOctagon, ChevronLeft, ChevronRight, Coins, FileSpreadsheet, Inbox, Lock, Percent, Scale, TrendingUp, X } from "lucide-react";
import { providersApi, reconciliationApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { cn, formatDateTime, formatMoney, formatNumber, formatPercent, formatReporting, reportingCurrency, timeAgo } from "@/lib/utils";
import { Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Label, PageHeader, Segmented, Select, Skeleton } from "@/components/ui/primitives";
import { SortHeader, useSort } from "@/components/ui/sort";
import { AnimatedNumber } from "@/components/dashboard/widgets";
import { EChart, palette } from "@/components/charts/echart";
import { UploadSettlementDialog } from "@/components/reconciliation/upload-dialog";
import { ExceptionDrawer } from "@/components/reconciliation/exception-drawer";
import { FeeScheduleTab } from "@/components/reconciliation/fee-schedule-tab";
import {
  BatchStatusBadge, EXCEPTION_STATUSES, EXCEPTION_TYPES, ExceptionStatusBadge, ExceptionTypeBadge, isActive, useAgeLabel, useReconLabel,
} from "@/components/reconciliation/shared";
import type { MatchRatePoint, ReconException, ReconExceptionStatus, ReconExceptionType, ReconSummary, SettlementBatch } from "@/types/api";

const DAYS = 30;
type Tab = "exceptions" | "batches" | "fees";

export default function ReconciliationPage() {
  const t = useTranslations("reconciliation.access");
  const allowed = usePermission("RECON_READ");
  if (!allowed) {
    return (
      <Card>
        <Empty icon={<Lock className="h-8 w-8" aria-hidden />} title={t("title")} hint={t("hint")} />
      </Card>
    );
  }
  return <Reconciliation />;
}

function Reconciliation() {
  const t = useTranslations("reconciliation");
  const canManage = usePermission("RECON_MANAGE");
  const [tab, setTab] = useState<Tab>("exceptions");
  const [batchFilter, setBatchFilter] = useState<string | undefined>();
  const [selected, setSelected] = useState<string | null>(null);
  const summary = useQuery({ queryKey: ["recon", "summary", DAYS], queryFn: () => reconciliationApi.summary(DAYS), refetchInterval: 30_000 });
  const trend = useQuery({ queryKey: ["recon", "trend", DAYS], queryFn: () => reconciliationApi.trend(DAYS) });

  return (
    <div className="space-y-5">
      <PageHeader
        title={t("page.title")}
        subtitle={t("page.subtitle")}
        actions={canManage ? <UploadSettlementDialog /> : undefined}
      />

      <ErrorNote message={summary.isError ? errorMessage(summary.error) : null} />
      <KpiRow summary={summary.data} />

      <div className="grid gap-5 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader title={t("chart.title")} subtitle={t("chart.subtitle", { days: DAYS })} icon={<TrendingUp className="h-4 w-4" aria-hidden />} />
          <CardBody>
            {trend.isPending ? <Skeleton className="h-[240px] w-full" /> : <MatchRateChart points={trend.data ?? []} />}
          </CardBody>
        </Card>
        <Card>
          <CardHeader title={t("openByType.title")} icon={<AlertOctagon className="h-4 w-4" aria-hidden />} />
          <CardBody>
            <OpenByType summary={summary.data} />
          </CardBody>
        </Card>
      </div>

      <Segmented<Tab>
        value={tab}
        onChange={setTab}
        options={[
          { value: "exceptions", label: t("tabs.exceptions") },
          { value: "batches", label: t("tabs.batches") },
          { value: "fees", label: t("tabs.fees") },
        ]}
      />

      {tab === "exceptions" && (
        <ExceptionQueue batch={batchFilter} onClearBatch={() => setBatchFilter(undefined)} onSelect={setSelected} />
      )}
      {tab === "batches" && (
        <BatchesTable onOpen={(reference) => { setBatchFilter(reference); setTab("exceptions"); }} />
      )}
      {tab === "fees" && <FeeScheduleTab />}

      <ExceptionDrawer reference={selected} onClose={() => setSelected(null)} />
    </div>
  );
}

// ------------------------------------------------------------------ KPIs
function KpiRow({ summary }: { summary?: ReconSummary }) {
  const t = useTranslations("reconciliation.kpi");
  if (!summary) {
    return (
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {Array.from({ length: 4 }, (_, i) => <Skeleton key={i} className="h-[104px] w-full" />)}
      </div>
    );
  }
  const noRate = summary.matchRate === undefined || summary.matchRate === null;
  return (
    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
      <Kpi label={t("matchRate")} icon={<Percent className="h-4 w-4" aria-hidden />} value={summary.matchRate ?? 0}
        format={(v) => (noRate ? "—" : formatPercent(v, 1))}
        hint={t("matchRateHint", { matched: formatNumber(summary.matchedLines), total: formatNumber(summary.reconciledLines), days: summary.days })}
        tone={noRate ? undefined : summary.matchRate! >= 98 ? "good" : summary.matchRate! >= 90 ? "warn" : "bad"} />
      <Kpi label={t("amountAtRisk")} icon={<Scale className="h-4 w-4" aria-hidden />} value={summary.amountAtRiskUsd}
        format={(v) => formatReporting(v, true)} hint={t("amountAtRiskHint", { currency: reportingCurrency() })}
        tone={summary.amountAtRiskUsd > 0 ? "bad" : "good"} />
      <Kpi label={t("openExceptions")} icon={<Inbox className="h-4 w-4" aria-hidden />} value={summary.openExceptions}
        format={(v) => formatNumber(Math.round(v))}
        hint={t("openExceptionsHint", { count: summary.batches, n: formatNumber(summary.batches), days: summary.days })}
        tone={summary.openExceptions > 0 ? "warn" : "good"} />
      <Kpi label={t("feeLeakage")} icon={<Coins className="h-4 w-4" aria-hidden />} value={summary.feeLeakageUsd}
        format={(v) => formatReporting(v, true)} hint={t("feeLeakageHint", { days: summary.days })}
        tone={summary.feeLeakageUsd > 0 ? "bad" : "good"} />
    </div>
  );
}

function Kpi({ label, icon, value, format, hint, tone }: {
  label: string; icon: React.ReactNode; value: number; format: (v: number) => string; hint: string; tone?: "good" | "warn" | "bad";
}) {
  return (
    <Card className="p-4 transition-colors hover:border-jade-500/40">
      <div className="flex items-center justify-between">
        <p className="text-[11px] font-medium uppercase tracking-wider text-muted">{label}</p>
        <span className={cn("text-muted", tone === "good" && "text-jade-400", tone === "warn" && "text-warning", tone === "bad" && "text-danger")}>{icon}</span>
      </div>
      <p className="mt-2 font-display text-2xl font-semibold tabular-nums ltr-nums"><AnimatedNumber value={value} format={format} /></p>
      <p className="mt-1 text-xs text-muted">{hint}</p>
    </Card>
  );
}

// ------------------------------------------------------------------ charts
function MatchRateChart({ points }: { points: MatchRatePoint[] }) {
  const t = useTranslations("reconciliation.chart");
  if (!points.length) {
    return <Empty icon={<TrendingUp className="h-6 w-6" aria-hidden />} title={t("emptyTitle")} hint={t("emptyHint")} />;
  }
  const rateName = t("matchRate");
  const linesName = t("lines");
  return (
    <EChart
      height={240}
      label={t("label", { days: DAYS })}
      option={{
        tooltip: { trigger: "axis" },
        legend: { data: [rateName, linesName] },
        xAxis: { type: "category", data: points.map((p) => p.day.slice(5)), axisTick: { show: false } },
        yAxis: [
          { type: "value", min: (v: { min: number }) => Math.max(0, Math.floor(v.min / 10) * 10), max: 100, axisLabel: { formatter: "{value}%" } },
          { type: "value", splitLine: { show: false } },
        ],
        series: [
          { name: linesName, type: "bar", yAxisIndex: 1, data: points.map((p) => p.lines), itemStyle: { color: palette[6], opacity: 0.35, borderRadius: [3, 3, 0, 0] }, barMaxWidth: 18 },
          {
            name: rateName, type: "line", smooth: true, symbolSize: 6, data: points.map((p) => p.matchRate ?? null),
            lineStyle: { width: 2, color: palette[0] }, itemStyle: { color: palette[0] },
            markLine: { silent: true, symbol: "none", lineStyle: { color: palette[2], type: "dashed" }, data: [{ yAxis: 98 }], label: { formatter: t("target", { value: 98 }), color: palette[2] } },
          },
        ],
      }}
    />
  );
}

function OpenByType({ summary }: { summary?: ReconSummary }) {
  const t = useTranslations("reconciliation.openByType");
  const label = useReconLabel();
  if (!summary) return <Skeleton className="h-[200px] w-full" />;
  const max = Math.max(1, ...EXCEPTION_TYPES.map((type) => summary.openByType[type] ?? 0));
  if (summary.openExceptions === 0) {
    return <Empty icon={<Inbox className="h-6 w-6" aria-hidden />} title={t("emptyTitle")} hint={t("emptyHint")} />;
  }
  return (
    <ul className="space-y-3">
      {EXCEPTION_TYPES.map((type) => {
        const n = summary.openByType[type] ?? 0;
        return (
          <li key={type}>
            <div className="mb-1 flex justify-between text-sm">
              <span>{label("types", type)}</span>
              <span className="tabular-nums text-muted">{formatNumber(n)}</span>
            </div>
            <div className="h-1.5 overflow-hidden rounded-full bg-surface-2" aria-hidden>
              <div className="h-full rounded-full bg-jade-500/70" style={{ width: `${(n * 100) / max}%` }} />
            </div>
          </li>
        );
      })}
    </ul>
  );
}

// ------------------------------------------------------------------ exception queue
type StatusFilter = "ACTIVE" | "ALL" | ReconExceptionStatus;
type ExceptionSortKey = "reference" | "type" | "status" | "provider" | "paymentRef" | "atRisk" | "assignee" | "age";

const exceptionAccessors: Record<ExceptionSortKey, (e: ReconException) => string | number | null | undefined> = {
  reference: (e) => e.reference,
  type: (e) => e.type,
  status: (e) => e.status,
  provider: (e) => e.providerName,
  paymentRef: (e) => e.paymentReference ?? e.providerReference,
  atRisk: (e) => e.amountAtRiskUsd,
  assignee: (e) => e.assignee,
  age: (e) => e.ageHours,
};

function ExceptionQueue({ batch, onClearBatch, onSelect }: { batch?: string; onClearBatch: () => void; onSelect: (reference: string) => void }) {
  const t = useTranslations("reconciliation");
  const label = useReconLabel();
  const ageLabel = useAgeLabel();
  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list });
  const [type, setType] = useState<ReconExceptionType | "">("");
  const [status, setStatus] = useState<StatusFilter>("ACTIVE");
  const [provider, setProvider] = useState("");
  const [page, setPage] = useState(0);
  const statuses: ReconExceptionStatus[] | undefined =
    status === "ACTIVE" ? ["OPEN", "INVESTIGATING"] : status === "ALL" ? undefined : [status];

  const list = useQuery({
    queryKey: ["recon", "exceptions", { type, status, provider, batch, page }],
    queryFn: () => reconciliationApi.exceptions({ type: type ? [type] : undefined, status: statuses, provider: provider || undefined, batch, page, size: 25 }),
    placeholderData: keepPreviousData,
  });
  const sorted = useSort(list.data?.items, exceptionAccessors);
  const change = (fn: () => void) => { fn(); setPage(0); };
  const th = "px-4 py-3 font-medium";

  return (
    <Card className="overflow-hidden">
      <CardBody className="grid grid-cols-1 gap-3 border-b border-border sm:grid-cols-3 lg:grid-cols-4">
        <div>
          <Label htmlFor="rex-type">{t("filters.type")}</Label>
          <Select id="rex-type" className="w-full" value={type} onChange={(e) => change(() => setType(e.target.value as ReconExceptionType | ""))}>
            <option value="">{t("filters.allTypes")}</option>
            {EXCEPTION_TYPES.map((x) => <option key={x} value={x}>{label("types", x)}</option>)}
          </Select>
        </div>
        <div>
          <Label htmlFor="rex-status">{t("filters.status")}</Label>
          <Select id="rex-status" className="w-full" value={status} onChange={(e) => change(() => setStatus(e.target.value as StatusFilter))}>
            <option value="ACTIVE">{t("filters.active")}</option>
            <option value="ALL">{t("filters.allStatuses")}</option>
            {EXCEPTION_STATUSES.map((s) => <option key={s} value={s}>{label("statuses", s)}</option>)}
          </Select>
        </div>
        <div>
          <Label htmlFor="rex-provider">{t("filters.provider")}</Label>
          <Select id="rex-provider" className="w-full" value={provider} onChange={(e) => change(() => setProvider(e.target.value))}>
            <option value="">{t("filters.allProviders")}</option>
            {providers.data?.map((p) => <option key={p.code} value={p.code}>{p.name}</option>)}
          </Select>
        </div>
        {batch && (
          <div className="flex items-end">
            <span className="inline-flex items-center gap-1 rounded-full border border-jade-500/30 bg-jade-500/10 py-0.5 ps-2.5 pe-1 text-xs text-jade-400">
              {t.rich("filters.batch", { reference: batch, ref: (chunks) => <span dir="ltr" className="font-mono">{chunks}</span> })}
              <button type="button" onClick={() => { onClearBatch(); setPage(0); }} aria-label={t("filters.clearBatch")} className="cursor-pointer rounded-full p-0.5 hover:bg-jade-500/20">
                <X className="h-3 w-3" aria-hidden />
              </button>
            </span>
          </div>
        )}
      </CardBody>
      <ErrorNote message={list.isError ? errorMessage(list.error) : null} />
      {list.isPending ? (
        <div className="space-y-2 p-5">{Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}</div>
      ) : !list.data?.items.length ? (
        <Empty icon={<Inbox className="h-6 w-6" aria-hidden />} title={t("exceptions.emptyTitle")} hint={t("exceptions.emptyHint")} />
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full min-w-[960px] text-sm">
            <caption className="sr-only">{t("exceptions.caption")}</caption>
            <thead>
              <tr className="border-b border-border text-start text-xs uppercase tracking-wider text-muted">
                <SortHeader className={cn(th, "text-start")} label={t("exceptions.columns.exception")} column="reference" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-start")} label={t("exceptions.columns.type")} column="type" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-start")} label={t("exceptions.columns.status")} column="status" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-start")} label={t("exceptions.columns.provider")} column="provider" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-start")} label={t("exceptions.columns.reference")} column="paymentRef" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-end")} align="end" label={t("exceptions.columns.atRisk")} column="atRisk" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-start")} label={t("exceptions.columns.assignee")} column="assignee" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-end")} align="end" label={t("exceptions.columns.age")} column="age" sort={sorted.sort} onSort={sorted.toggle} />
              </tr>
            </thead>
            <tbody>
              {sorted.rows.map((e) => (
                <tr
                  key={e.reference}
                  onClick={() => onSelect(e.reference)}
                  className="cursor-pointer border-b border-border/60 transition-colors hover:bg-surface-2/60 focus-within:bg-surface-2/60"
                >
                  <td className="px-4 py-2.5">
                    <button
                      type="button"
                      onClick={(ev) => { ev.stopPropagation(); onSelect(e.reference); }}
                      aria-label={t("exceptions.open", { reference: e.reference })}
                      className="cursor-pointer rounded font-mono text-xs text-jade-400 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-jade-400/60"
                      dir="ltr"
                    >
                      {e.reference}
                    </button>
                  </td>
                  <td className="px-4 py-2.5"><ExceptionTypeBadge type={e.type} /></td>
                  <td className="px-4 py-2.5"><ExceptionStatusBadge status={e.status} /></td>
                  <td className="px-4 py-2.5">{e.providerName}</td>
                  <td className="px-4 py-2.5 font-mono text-xs text-muted"><span dir="ltr">{e.paymentReference ?? e.providerReference ?? "—"}</span></td>
                  <td className="px-4 py-2.5 text-end font-medium tabular-nums"><span className="ltr-nums">{formatMoney(e.amountAtRisk, e.currency)}</span></td>
                  <td className="px-4 py-2.5 text-muted"><span dir="ltr">{e.assignee ?? "—"}</span></td>
                  <td className="px-4 py-2.5 text-end tabular-nums text-muted" title={formatDateTime(e.createdAt)}>{ageLabel(e.ageHours)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {list.data && list.data.totalItems > 0 && (
        <Pager page={list.data.page} totalPages={list.data.totalPages}
          total={t("exceptions.count", { count: list.data.totalItems, n: formatNumber(list.data.totalItems) })} onPage={setPage} />
      )}
    </Card>
  );
}

// ------------------------------------------------------------------ batches
type BatchSortKey = "reference" | "provider" | "status" | "lines" | "matchRate" | "exceptions" | "gross" | "imported";

const batchAccessors: Record<BatchSortKey, (b: SettlementBatch) => string | number | null | undefined> = {
  reference: (b) => b.reference,
  provider: (b) => b.providerName,
  status: (b) => b.status,
  lines: (b) => b.totalLines,
  matchRate: (b) => b.matchRate,
  exceptions: (b) => b.exceptions,
  gross: (b) => b.grossAmountUsd,
  imported: (b) => b.createdAt,
};

function BatchesTable({ onOpen }: { onOpen: (reference: string) => void }) {
  const t = useTranslations("reconciliation.batches");
  const [page, setPage] = useState(0);
  const batches = useQuery({
    queryKey: ["recon", "batches", page],
    queryFn: () => reconciliationApi.batches(undefined, page, 10),
    placeholderData: keepPreviousData,
    refetchInterval: (q) => (q.state.data?.items.some((b) => isActive(b.status)) ? 2_000 : 30_000),
  });
  const sorted = useSort(batches.data?.items, batchAccessors);
  const th = "px-4 py-3 font-medium";

  return (
    <Card className="overflow-hidden">
      <ErrorNote message={batches.isError ? errorMessage(batches.error) : null} />
      {batches.isPending ? (
        <div className="space-y-2 p-5">{Array.from({ length: 4 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}</div>
      ) : !batches.data?.items.length ? (
        <Empty icon={<FileSpreadsheet className="h-6 w-6" aria-hidden />} title={t("emptyTitle")} hint={t("emptyHint")} />
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full min-w-[980px] text-sm">
            <caption className="sr-only">{t("caption")}</caption>
            <thead>
              <tr className="border-b border-border text-start text-xs uppercase tracking-wider text-muted">
                <SortHeader className={cn(th, "text-start")} label={t("columns.batch")} column="reference" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-start")} label={t("columns.provider")} column="provider" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-start")} label={t("columns.status")} column="status" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-end")} align="end" label={t("columns.lines")} column="lines" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-end")} align="end" label={t("columns.matchRate")} column="matchRate" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-end")} align="end" label={t("columns.exceptions")} column="exceptions" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-end")} align="end" label={t("columns.gross", { currency: reportingCurrency() })} column="gross" sort={sorted.sort} onSort={sorted.toggle} />
                <SortHeader className={cn(th, "text-start")} label={t("columns.imported")} column="imported" sort={sorted.sort} onSort={sorted.toggle} />
                <th scope="col" className="px-4 py-3"><span className="sr-only">{t("columns.actions")}</span></th>
              </tr>
            </thead>
            <tbody>
              {sorted.rows.map((b) => <BatchRow key={b.reference} batch={b} onOpen={onOpen} />)}
            </tbody>
          </table>
        </div>
      )}
      {batches.data && batches.data.totalItems > 0 && (
        <Pager page={batches.data.page} totalPages={batches.data.totalPages}
          total={t("count", { count: batches.data.totalItems, n: formatNumber(batches.data.totalItems) })} onPage={setPage} />
      )}
    </Card>
  );
}

function BatchRow({ batch: b, onOpen }: { batch: SettlementBatch; onOpen: (reference: string) => void }) {
  const t = useTranslations("reconciliation.batches");
  const active = isActive(b.status);
  return (
    <tr className="border-b border-border/60 transition-colors hover:bg-surface-2/60">
      <td className="px-4 py-2.5">
        <p className="font-mono text-xs text-jade-400" dir="ltr">{b.reference}</p>
        <p className="max-w-[220px] truncate text-xs text-muted" title={b.fileName} dir="ltr">{b.fileName}</p>
      </td>
      <td className="px-4 py-2.5">{b.providerName}</td>
      <td className="px-4 py-2.5">
        <div className="flex items-center gap-2">
          <BatchStatusBadge status={b.status} />
          {active && (
            <div className="h-1.5 w-20 overflow-hidden rounded-full bg-surface-2" role="progressbar" aria-label={t("progress", { reference: b.reference })}
              aria-valuenow={b.progressPercent} aria-valuemin={0} aria-valuemax={100}>
              <div className="h-full rounded-full bg-jade-500 transition-all duration-500" style={{ width: `${b.progressPercent}%` }} />
            </div>
          )}
        </div>
        {b.status === "FAILED" && b.errorMessage && <p className="mt-1 text-xs text-danger">{b.errorMessage}</p>}
      </td>
      <td className="px-4 py-2.5 text-end tabular-nums">
        {formatNumber(b.totalLines)}
        {b.rejectedLines > 0 && <Badge tone="amber" className="ms-2">{t("rejected", { count: formatNumber(b.rejectedLines) })}</Badge>}
      </td>
      <td className="px-4 py-2.5 text-end tabular-nums">{formatPercent(b.matchRate)}</td>
      <td className="px-4 py-2.5 text-end tabular-nums">{active ? "…" : formatNumber(b.exceptions)}</td>
      <td className="px-4 py-2.5 text-end tabular-nums"><span className="ltr-nums">{formatReporting(b.grossAmountUsd, true)}</span></td>
      <td className="px-4 py-2.5 whitespace-nowrap text-muted" title={formatDateTime(b.createdAt)}>
        {timeAgo(b.createdAt)}
        {b.uploadedBy && <span className="block text-xs" dir="ltr">{b.uploadedBy}</span>}
      </td>
      <td className="px-4 py-2.5 text-end">
        <Button variant="ghost" size="sm" onClick={() => onOpen(b.reference)} disabled={active || b.exceptions === 0}>
          {t("viewExceptions")}
        </Button>
      </td>
    </tr>
  );
}

function Pager({ page, totalPages, total, onPage }: { page: number; totalPages: number; total: string; onPage: (p: number) => void }) {
  const t = useTranslations("reconciliation.pager");
  const tc = useTranslations("common.table");
  return (
    <div className="flex items-center justify-between gap-3 border-t border-border px-4 py-3 text-xs text-muted">
      <span>{total}</span>
      <div className="flex items-center gap-2">
        <Button variant="secondary" size="sm" onClick={() => onPage(page - 1)} disabled={page <= 0} aria-label={t("previous")}>
          <ChevronLeft className="h-4 w-4 rtl:rotate-180" aria-hidden />
        </Button>
        <span>{tc("page", { page: formatNumber(page + 1), pages: formatNumber(Math.max(totalPages, 1)) })}</span>
        <Button variant="secondary" size="sm" onClick={() => onPage(page + 1)} disabled={page + 1 >= totalPages} aria-label={t("next")}>
          <ChevronRight className="h-4 w-4 rtl:rotate-180" aria-hidden />
        </Button>
      </div>
    </div>
  );
}
