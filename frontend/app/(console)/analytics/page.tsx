"use client";

import { useMemo, useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import type { EChartsOption } from "echarts";
import {
  Activity, BarChart3, Bot, FileText, Globe, PieChart, ShieldAlert, Sparkles, TrendingDown, TrendingUp, TriangleAlert, Zap,
} from "lucide-react";
import { aiApi, analyticsApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import {
  change, cn, countryName, flag, formatDate, formatDateTime, formatMoney, formatNumber, formatPercent, formatReporting, formatTime, humanize,
  reportingCurrency, successRate, toReporting,
} from "@/lib/utils";
import { useEnumLabel } from "@/components/ui/enum-label";
import { SortHeader, useSort } from "@/components/ui/sort";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, PageHeader, Segmented, Skeleton,
} from "@/components/ui/primitives";
import { EChart, palette } from "@/components/charts/echart";
import { ReportingTools } from "@/components/analytics/reporting-tools";
import type { Breakdown, Corridor, Kpi, ProviderPerformance, TimeBucket } from "@/types/api";

type Window = "PT1H" | "PT24H" | "P7D" | "P30D";

const WINDOWS: { value: Window; bucket: string }[] = [
  { value: "PT1H", bucket: "PT5M" },
  { value: "PT24H", bucket: "PT1H" },
  { value: "P7D", bucket: "PT6H" },
  { value: "P30D", bucket: "P1D" },
];

const KPI_KEYS = new Set(["volume", "transactions", "successRate", "p95Latency", "revenueAtRisk", "highRisk", "stuck", "customers"]);

type Translate = ReturnType<typeof useTranslations>;

/** KPIs where an increase is bad news. */
const INVERSE_KPIS = new Set(["p95Latency", "revenueAtRisk", "highRisk", "stuck"]);

const RISK_COLORS: Record<string, string> = { LOW: "#17996f", MEDIUM: "#e0a33b", HIGH: "#e7773d", CRITICAL: "#e5484d" };

/** Time-axis tick in the organisation's time zone and the user's calendar. */
function bucketLabel(iso: string, range: Window) {
  if (range === "PT1H" || range === "PT24H") return formatTime(iso);
  if (range === "P7D") return `${formatDate(iso)}\n${formatTime(iso)}`;
  return formatDate(iso);
}

function formatKpi(kpi: Kpi, t: Translate) {
  switch (kpi.unit) {
    case "USD": return formatReporting(kpi.value, true);
    case "%": return formatPercent(kpi.value, 2);
    case "ms": return t("units.ms", { value: formatNumber(kpi.value) });
    default: return formatNumber(kpi.value, kpi.value >= 100_000);
  }
}

export default function AnalyticsPage() {
  const t = useTranslations("analytics");
  const enumLabel = useEnumLabel();
  const currency = reportingCurrency();
  const [range, setRange] = useState<Window>("PT24H");
  const bucket = WINDOWS.find((w) => w.value === range)?.bucket ?? "PT1H";

  const overview = useQuery({ queryKey: ["analytics", "overview", range], queryFn: () => analyticsApi.overview(range) });
  const series = useQuery({ queryKey: ["analytics", "timeseries", range, bucket], queryFn: () => analyticsApi.timeseries(range, bucket) });
  const providers = useQuery({ queryKey: ["analytics", "providers", range], queryFn: () => analyticsApi.providers(range) });
  const methods = useQuery({ queryKey: ["analytics", "methods", range], queryFn: () => analyticsApi.methods(range) });
  const risk = useQuery({ queryKey: ["analytics", "risk", range], queryFn: () => analyticsApi.risk(range) });
  const failures = useQuery({ queryKey: ["analytics", "failure-reasons", range], queryFn: () => analyticsApi.failureReasons(range) });
  const corridors = useQuery({ queryKey: ["analytics", "corridors", range], queryFn: () => analyticsApi.corridors(range) });

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("title")}
        subtitle={t("subtitle")}
        actions={<Segmented value={range} options={WINDOWS.map(({ value }) => ({ value, label: t(`windows.${value}`) }))} onChange={setRange} />}
      />

      <KpiStrip loading={overview.isLoading} kpis={overview.data?.kpis} error={overview.error} />

      <BriefingCard />

      <div className="grid gap-6 xl:grid-cols-3">
        <ChartCard
          className="xl:col-span-2"
          icon={<BarChart3 className="h-4 w-4" />}
          title={t("volume.title")}
          subtitle={t("volume.subtitle", { currency })}
          loading={series.isLoading}
          error={series.error}
          empty={!series.data?.length}
        >
          {series.data && <VolumeChart data={series.data} range={range} />}
        </ChartCard>
        <ChartCard
          icon={<Activity className="h-4 w-4" />}
          title={t("successRate.title")}
          subtitle={t("successRate.subtitle")}
          loading={series.isLoading}
          error={series.error}
          empty={!series.data?.length}
        >
          {series.data && <SuccessRateChart data={series.data} range={range} />}
        </ChartCard>
      </div>

      <ChartCard
        icon={<Zap className="h-4 w-4" />}
        title={t("providers.title")}
        subtitle={t("providers.subtitle")}
        loading={providers.isLoading}
        error={providers.error}
        empty={!providers.data?.length}
      >
        {providers.data && <ProviderChart data={providers.data} />}
      </ChartCard>

      <div className="grid gap-6 lg:grid-cols-2 xl:grid-cols-3">
        <ChartCard
          icon={<PieChart className="h-4 w-4" />}
          title={t("methods.title")}
          subtitle={t("methods.subtitle")}
          loading={methods.isLoading}
          error={methods.error}
          empty={!methods.data?.length}
        >
          {methods.data && <DonutChart data={methods.data} label={t("methods.label")} labelFor={(v) => enumLabel("method", v)} />}
        </ChartCard>
        <ChartCard
          icon={<ShieldAlert className="h-4 w-4" />}
          title={t("risk.title")}
          subtitle={t("risk.subtitle")}
          loading={risk.isLoading}
          error={risk.error}
          empty={!risk.data?.length}
        >
          {risk.data && <DonutChart data={risk.data} colors={RISK_COLORS} label={t("risk.label")} labelFor={(v) => enumLabel("risk", v)} />}
        </ChartCard>
        <ChartCard
          className="lg:col-span-2 xl:col-span-1"
          icon={<TriangleAlert className="h-4 w-4" />}
          title={t("failures.title")}
          subtitle={t("failures.subtitle")}
          loading={failures.isLoading}
          error={failures.error}
          empty={!failures.data?.length}
        >
          {failures.data && <FailureChart data={failures.data} />}
        </ChartCard>
      </div>

      <CorridorsCard data={corridors.data} loading={corridors.isLoading} error={corridors.error} />

      <ReportingTools />
    </div>
  );
}

// ---------------------------------------------------------------- corridors

function CorridorsCard({ data, loading, error }: { data?: Corridor[]; loading: boolean; error: unknown }) {
  const t = useTranslations("analytics");
  const { rows, sort, toggle } = useSort(data, {
    country: (c: Corridor) => countryName(c.country),
    count: (c: Corridor) => c.count,
    volume: (c: Corridor) => c.volumeUsd,
    successRate: (c: Corridor) => c.successRate,
  });
  return (
    <Card>
      <CardHeader icon={<Globe className="h-4 w-4" />} title={t("corridors.title")} subtitle={t("corridors.subtitle")} />
      <CardBody>
        {error ? (
          <ErrorNote message={errorMessage(error)} />
        ) : loading ? (
          <div className="space-y-2">{Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-9 w-full" />)}</div>
        ) : !rows.length ? (
          <Empty title={t("corridors.empty")} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[520px] text-sm">
              <caption className="sr-only">{t("corridors.caption")}</caption>
              <thead>
                <tr className="border-b border-border text-start text-[11px] uppercase tracking-wider text-muted">
                  <SortHeader label={t("corridors.country")} column="country" sort={sort} onSort={toggle} className="py-2 pe-3 text-start font-medium" />
                  <SortHeader label={t("corridors.payments")} column="count" sort={sort} onSort={toggle} align="end" className="py-2 pe-3 text-end font-medium" />
                  <SortHeader label={t("corridors.volume", { currency: reportingCurrency() })} column="volume" sort={sort} onSort={toggle} align="end" className="py-2 pe-3 text-end font-medium" />
                  <SortHeader label={t("corridors.successRate")} column="successRate" sort={sort} onSort={toggle} className="py-2 text-start font-medium" />
                </tr>
              </thead>
              <tbody>
                {rows.map((c) => (
                  <tr key={c.country} className="border-b border-border/50 last:border-0">
                    <td className="py-2.5 pe-3">
                      <span className="me-2 text-base" aria-hidden>{flag(c.country)}</span>
                      <span>{countryName(c.country)}</span>
                      <span className="ms-2 font-mono text-xs text-muted">{c.country}</span>
                    </td>
                    <td className="py-2.5 pe-3 text-end font-mono">{formatNumber(c.count)}</td>
                    <td className="py-2.5 pe-3 text-end font-mono ltr-nums">{formatReporting(c.volumeUsd)}</td>
                    <td className="py-2.5">
                      <div className="flex items-center gap-2">
                        <div className="h-1.5 w-24 overflow-hidden rounded-full bg-surface-2" aria-hidden>
                          <div
                            className={cn("h-full rounded-full", c.successRate >= 95 ? "bg-jade-500" : c.successRate >= 85 ? "bg-warning" : "bg-danger")}
                            style={{ width: `${Math.min(100, Math.max(0, c.successRate))}%` }}
                          />
                        </div>
                        <span className="font-mono text-xs">{formatPercent(c.successRate)}</span>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </CardBody>
    </Card>
  );
}

// ---------------------------------------------------------------- KPI strip

function KpiStrip({ loading, kpis, error }: { loading: boolean; kpis?: Kpi[]; error: unknown }) {
  const t = useTranslations("analytics");
  if (error) return <ErrorNote message={errorMessage(error)} />;
  if (loading || !kpis) {
    return (
      <div className="grid grid-cols-2 gap-4 md:grid-cols-4">
        {Array.from({ length: 8 }).map((_, i) => <Skeleton key={i} className="h-24 rounded-2xl" />)}
      </div>
    );
  }
  return (
    <div className="grid grid-cols-2 gap-4 md:grid-cols-4">
      {kpis.map((kpi) => {
        const delta = change(kpi.value, kpi.previous);
        const good = delta === undefined ? undefined : INVERSE_KPIS.has(kpi.key) ? delta <= 0 : delta >= 0;
        return (
          <Card key={kpi.key} className="p-4">
            <p className="text-[11px] uppercase tracking-wider text-muted">{KPI_KEYS.has(kpi.key) ? t(`kpis.${kpi.key}`) : kpi.label}</p>
            <p className="mt-1.5 font-display text-2xl font-semibold ltr-nums">{formatKpi(kpi, t)}</p>
            {delta === undefined ? (
              <p className="mt-1 text-xs text-muted">{t("kpi.noPrior")}</p>
            ) : (
              <p className={cn("mt-1 inline-flex items-center gap-1 text-xs", good ? "text-jade-400" : "text-danger")}>
                {delta >= 0 ? <TrendingUp className="h-3.5 w-3.5" aria-hidden /> : <TrendingDown className="h-3.5 w-3.5" aria-hidden />}
                <span className="ltr-nums">{delta >= 0 ? "+" : "−"}{formatPercent(Math.abs(delta))}</span>
                <span className="text-muted">{t("kpi.vsPrev")}</span>
              </p>
            )}
          </Card>
        );
      })}
    </div>
  );
}

// ---------------------------------------------------------------- AI briefing

function BriefingCard() {
  const t = useTranslations("analytics");
  const canUseAi = usePermission("AI_USE");
  const briefing = useMutation({ mutationFn: aiApi.briefing });

  if (!canUseAi) return null;
  return (
    <Card className="relative overflow-hidden">
      <div className="pointer-events-none absolute -start-20 -top-20 h-48 w-48 rounded-full bg-jade-500/10 blur-3xl" aria-hidden />
      <CardHeader
        icon={<Sparkles className="h-4 w-4" />}
        title={t("briefing.title")}
        subtitle={briefing.data ? t("briefing.generatedAt", { time: formatDateTime(briefing.data.generatedAt) }) : t("briefing.subtitle")}
        actions={
          <Button size="sm" variant={briefing.data ? "outline" : "primary"} loading={briefing.isPending} onClick={() => briefing.mutate()}>
            {!briefing.isPending && <FileText className="h-4 w-4" aria-hidden />}
            {briefing.data ? t("briefing.regenerate") : t("briefing.generate")}
          </Button>
        }
      />
      <CardBody>
        <ErrorNote message={briefing.error ? errorMessage(briefing.error) : null} />
        {briefing.isPending ? (
          <div className="space-y-2">
            <Skeleton className="h-4 w-1/3" />
            <Skeleton className="h-3 w-full" />
            <Skeleton className="h-3 w-11/12" />
            <Skeleton className="h-3 w-4/5" />
          </div>
        ) : briefing.data ? (
          <>
            <div className="prose-ai" dir="auto" aria-live="polite">
              <ReactMarkdown remarkPlugins={[remarkGfm]}>{briefing.data.markdown}</ReactMarkdown>
            </div>
            <div className="mt-4 border-t border-border pt-3">
              <Badge tone="brass"><Bot className="h-3 w-3" aria-hidden />{briefing.data.engine}</Badge>
            </div>
          </>
        ) : (
          !briefing.error && (
            <p className="text-sm text-muted">{t("briefing.intro")}</p>
          )
        )}
      </CardBody>
    </Card>
  );
}

// ---------------------------------------------------------------- chart shell

function ChartCard({ icon, title, subtitle, loading, error, empty, className, children }: {
  icon: React.ReactNode; title: string; subtitle?: string; loading: boolean; error: unknown; empty: boolean;
  className?: string; children: React.ReactNode;
}) {
  const t = useTranslations("analytics");
  return (
    <Card className={className}>
      <CardHeader icon={icon} title={title} subtitle={subtitle} />
      <CardBody>
        {error ? (
          <ErrorNote message={errorMessage(error)} />
        ) : loading ? (
          <Skeleton className="h-[260px] w-full" />
        ) : empty ? (
          <Empty title={t("noData")} className="h-[260px]" />
        ) : (
          children
        )}
      </CardBody>
    </Card>
  );
}

// ---------------------------------------------------------------- charts

function VolumeChart({ data, range }: { data: TimeBucket[]; range: Window }) {
  const t = useTranslations("analytics");
  const currency = reportingCurrency();
  const option = useMemo<EChartsOption>(() => {
    const volumeName = t("volume.seriesVolume", { currency });
    const countName = t("volume.seriesTransactions");
    return {
      tooltip: { trigger: "axis" },
      legend: { data: [volumeName, countName] },
      xAxis: { type: "category", boundaryGap: true, data: data.map((b) => bucketLabel(b.bucket, range)), splitLine: { show: false } },
      yAxis: [
        { type: "value", name: currency, axisLabel: { formatter: (v: number) => formatNumber(v, true) } },
        { type: "value", name: t("volume.axisTransactions"), splitLine: { show: false }, axisLabel: { formatter: (v: number) => formatNumber(v, true) } },
      ],
      series: [
        {
          name: volumeName,
          type: "line",
          smooth: true,
          showSymbol: false,
          data: data.map((b) => Math.round(toReporting(b.volumeUsd))),
          tooltip: { valueFormatter: (v) => (typeof v === "number" ? formatMoney(v, currency) : "—") },
          lineStyle: { width: 2, color: palette[0] },
          itemStyle: { color: palette[0] },
          areaStyle: {
            color: {
              type: "linear", x: 0, y: 0, x2: 0, y2: 1,
              colorStops: [{ offset: 0, color: "rgba(23,153,111,0.35)" }, { offset: 1, color: "rgba(23,153,111,0)" }],
            },
          },
          z: 3,
        },
        {
          name: countName,
          type: "bar",
          yAxisIndex: 1,
          data: data.map((b) => b.total),
          tooltip: { valueFormatter: (v) => (typeof v === "number" ? formatNumber(v) : "—") },
          barMaxWidth: 14,
          itemStyle: { color: "rgba(91,141,239,0.45)", borderRadius: [3, 3, 0, 0] },
        },
      ],
    };
  }, [data, range, t, currency]);
  return <EChart option={option} height={280} label={t("volume.label", { currency })} />;
}

function SuccessRateChart({ data, range }: { data: TimeBucket[]; range: Window }) {
  const t = useTranslations("analytics");
  const option = useMemo<EChartsOption>(() => {
    const rates = data.map((b) => (b.succeeded + b.failed === 0 ? null : Number(successRate(b).toFixed(2))));
    const present = rates.filter((r): r is number => r !== null);
    const min = present.length ? Math.max(0, Math.floor(Math.min(...present) - 2)) : 0;
    return {
      tooltip: { trigger: "axis", valueFormatter: (v) => (typeof v === "number" ? formatPercent(v, 2) : "—") },
      xAxis: { type: "category", data: data.map((b) => bucketLabel(b.bucket, range)), splitLine: { show: false } },
      yAxis: { type: "value", min, max: 100, axisLabel: { formatter: (v: number) => formatPercent(v, 0) } },
      series: [{
        name: t("successRate.series"),
        type: "line",
        smooth: true,
        showSymbol: false,
        connectNulls: true,
        data: rates,
        lineStyle: { width: 2, color: palette[0] },
        itemStyle: { color: palette[0] },
        markLine: {
          silent: true,
          symbol: "none",
          lineStyle: { type: "dashed", color: "#e0a33b" },
          label: { formatter: formatPercent(95, 0), color: "#e0a33b" },
          data: [{ yAxis: 95 }],
        },
      }],
    };
  }, [data, range, t]);
  return <EChart option={option} height={280} label={t("successRate.label")} />;
}

function ProviderChart({ data }: { data: ProviderPerformance[] }) {
  const t = useTranslations("analytics");
  const option = useMemo<EChartsOption>(() => {
    const successName = t("providers.seriesSuccess");
    const latencyName = t("providers.seriesLatency");
    return {
      tooltip: { trigger: "axis", axisPointer: { type: "shadow" } },
      legend: { data: [successName, latencyName] },
      xAxis: { type: "category", data: data.map((p) => p.code), axisLabel: { interval: 0, rotate: data.length > 8 ? 30 : 0 } },
      yAxis: [
        { type: "value", name: "%", max: 100, axisLabel: { formatter: (v: number) => formatPercent(v, 0) } },
        { type: "value", name: "ms", splitLine: { show: false }, axisLabel: { formatter: (v: number) => formatNumber(v, true) } },
      ],
      series: [
        {
          name: successName,
          type: "bar",
          barMaxWidth: 22,
          data: data.map((p) => Number(p.successRate.toFixed(2))),
          tooltip: { valueFormatter: (v) => (typeof v === "number" ? formatPercent(v, 2) : "—") },
          itemStyle: { color: palette[0], borderRadius: [4, 4, 0, 0] },
        },
        {
          name: latencyName,
          type: "bar",
          yAxisIndex: 1,
          barMaxWidth: 22,
          data: data.map((p) => p.p95LatencyMs),
          tooltip: { valueFormatter: (v) => (typeof v === "number" ? t("units.ms", { value: formatNumber(v) }) : "—") },
          itemStyle: { color: palette[3], borderRadius: [4, 4, 0, 0] },
        },
      ],
    };
  }, [data, t]);
  return <EChart option={option} height={300} label={t("providers.label")} />;
}

function DonutChart({ data, colors, label, labelFor }: {
  data: Breakdown[]; colors?: Record<string, string>; label: string; labelFor: (value: string) => string;
}) {
  const option = useMemo<EChartsOption>(() => ({
    tooltip: { trigger: "item", formatter: (p) => {
      const item = p as { name: string; value: number; percent: number };
      return `${item.name}: ${formatNumber(item.value)} (${formatPercent(item.percent)})`;
    } },
    legend: { type: "scroll", bottom: 0, top: "auto" },
    series: [{
      type: "pie",
      radius: ["52%", "76%"],
      center: ["50%", "45%"],
      avoidLabelOverlap: true,
      label: { show: false },
      itemStyle: { borderColor: "rgba(20,21,24,0.9)", borderWidth: 2, borderRadius: 4 },
      data: data.map((d, i) => ({
        name: labelFor(d.label),
        value: d.count,
        itemStyle: { color: colors?.[d.label] ?? palette[i % palette.length] },
      })),
    }],
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }), [data, colors, label]);
  return <EChart option={option} height={260} label={label} />;
}

function FailureChart({ data }: { data: Breakdown[] }) {
  const t = useTranslations("analytics");
  const option = useMemo<EChartsOption>(() => {
    const top = [...data].sort((a, b) => b.count - a.count).slice(0, 8).reverse();
    const reason = (code: string) => (t.has(`failureCodes.${code}`) ? t(`failureCodes.${code}`) : humanize(code));
    return {
      tooltip: { trigger: "axis", axisPointer: { type: "shadow" }, valueFormatter: (v) => (typeof v === "number" ? formatNumber(v) : "—") },
      grid: { left: 8, right: 24, top: 8, bottom: 8, containLabel: true },
      xAxis: { type: "value", axisLabel: { formatter: (v: number) => formatNumber(v, true) } },
      yAxis: {
        type: "category",
        data: top.map((d) => reason(d.label)),
        splitLine: { show: false },
        axisLabel: { width: 120, overflow: "truncate" },
      },
      series: [{
        name: t("failures.series"),
        type: "bar",
        barMaxWidth: 14,
        data: top.map((d) => d.count),
        itemStyle: { color: "#e5484d", borderRadius: [0, 4, 4, 0] },
      }],
    };
  }, [data, t]);
  return <EChart option={option} height={260} label={t("failures.label")} />;
}
