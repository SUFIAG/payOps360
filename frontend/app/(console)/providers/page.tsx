"use client";

import { useMemo, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import type { EChartsOption } from "echarts";
import { Activity, ArrowDown, ArrowUp, Network, Plus, Power, Route, Server, Trophy } from "lucide-react";
import { aiApi, providersApi, type ProviderInput } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { cn, formatDateTime, formatNumber, formatPercent, timeAgo } from "@/lib/utils";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, PageHeader, Select, Skeleton,
} from "@/components/ui/primitives";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import { confirmAction } from "@/components/ui/confirm";
import { useEnumLabel } from "@/components/ui/enum-label";
import { useSort } from "@/components/ui/sort";
import { HealthDot } from "@/components/ui/status";
import { EChart, palette } from "@/components/charts/echart";
import type { HealthStatus, Provider, ProviderType, RoutingRanking } from "@/types/api";

const PROVIDER_TYPES: ProviderType[] = [
  "CARD_ACQUIRER", "PAYMENT_GATEWAY", "DIGITAL_WALLET", "BANK_TRANSFER", "REAL_TIME_PAYMENTS", "REMITTANCE_CORRIDOR", "BNPL",
];

const healthTone: Record<HealthStatus, string> = {
  HEALTHY: "text-jade-400", DEGRADED: "text-warning", CRITICAL: "text-danger", UNKNOWN: "text-muted",
};

/** Worst first when sorted descending. */
const healthRank: Record<HealthStatus, number> = { HEALTHY: 0, UNKNOWN: 1, DEGRADED: 2, CRITICAL: 3 };

type SortKey = "name" | "health" | "successRate" | "latency" | "volume" | "cost";
const SORT_KEYS: SortKey[] = ["name", "health", "successRate", "latency", "volume", "cost"];

const sortAccessors: Record<SortKey, (p: Provider) => string | number | null | undefined> = {
  name: (p) => p.name.toLocaleLowerCase(),
  health: (p) => healthRank[p.health.status],
  successRate: (p) => p.health.successRate,
  latency: (p) => p.health.p95LatencyMs,
  volume: (p) => p.health.volume,
  cost: (p) => p.costBps,
};

/** Translated provider-type label; the shared enum table does not cover every type yet. */
function useTypeLabel() {
  const t = useTranslations("providers.types");
  const label = useEnumLabel();
  return (type?: string | null) => (type && t.has(type) ? t(type) : label("providerType", type));
}

export default function ProvidersPage() {
  const t = useTranslations("providers");
  const label = useEnumLabel();
  const canManage = usePermission("PROVIDER_MANAGE");
  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list, refetchInterval: 30_000 });
  const [selectedCode, setSelectedCode] = useState<string | null>(null);

  const list = useMemo(() => providers.data ?? [], [providers.data]);
  const { rows: sorted, sort, setSort } = useSort<Provider, SortKey>(list, sortAccessors, { key: "name", dir: "asc" });
  const selected = list.find((p) => p.code === selectedCode) ?? null;
  const counts = useMemo(() => {
    const c: Record<HealthStatus, number> = { HEALTHY: 0, DEGRADED: 0, CRITICAL: 0, UNKNOWN: 0 };
    list.forEach((p) => (c[p.health.status] += 1));
    return c;
  }, [list]);

  return (
    <div className="space-y-5">
      <PageHeader
        title={t("page.title")}
        subtitle={t("page.subtitle")}
        actions={
          <>
            {providers.data && (
              <div className="flex items-center gap-3 text-xs text-muted" role="group" aria-label={t("page.healthSummary")}>
                {(Object.keys(counts) as HealthStatus[]).filter((s) => counts[s] > 0).map((s) => (
                  <span key={s} className="inline-flex items-center gap-1.5">
                    <HealthDot status={s} />
                    {t("page.healthCount", { count: formatNumber(counts[s]), status: label("health", s) })}
                  </span>
                ))}
              </div>
            )}
            {canManage && <AddProviderDialog />}
          </>
        }
      />

      <ErrorNote message={providers.isError ? errorMessage(providers.error) : null} />

      <div className="grid gap-5 xl:grid-cols-3">
        <div className="space-y-4 xl:col-span-2">
          {list.length > 1 && (
            <div className="flex items-center justify-end gap-2">
              <Label htmlFor="provider-sort" className="mb-0">{t("sort.label")}</Label>
              <Select
                id="provider-sort"
                className="w-44"
                value={sort.key ?? "name"}
                onChange={(e) => {
                  const key = e.target.value as SortKey;
                  setSort({ key, dir: key === "name" || key === "latency" || key === "cost" ? "asc" : "desc" });
                }}
              >
                {SORT_KEYS.map((k) => <option key={k} value={k}>{t(`sort.${k}`)}</option>)}
              </Select>
              <Button
                variant="secondary"
                size="icon"
                onClick={() => setSort((s) => ({ ...s, dir: s.dir === "asc" ? "desc" : "asc" }))}
                aria-label={t("sort.toggleDir", { dir: sort.dir })}
                title={sort.dir === "asc" ? t("sort.asc") : t("sort.desc")}
              >
                {sort.dir === "asc" ? <ArrowUp className="h-4 w-4" aria-hidden /> : <ArrowDown className="h-4 w-4" aria-hidden />}
              </Button>
            </div>
          )}
          {providers.isPending ? (
            <div className="grid gap-4 sm:grid-cols-2">
              {Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-56" />)}
            </div>
          ) : list.length === 0 ? (
            <Card><Empty icon={<Network className="h-6 w-6" aria-hidden />} title={t("empty.title")} hint={canManage ? t("empty.hint") : undefined} /></Card>
          ) : (
            <ul className="grid gap-4 sm:grid-cols-2" aria-label={t("page.listLabel")}>
              {sorted.map((p) => (
                <li key={p.code}>
                  <ProviderCard
                    provider={p}
                    selected={p.code === selectedCode}
                    canManage={canManage}
                    onSelect={() => setSelectedCode(p.code === selectedCode ? null : p.code)}
                  />
                </li>
              ))}
            </ul>
          )}
        </div>

        <div className="space-y-5 xl:sticky xl:top-4 xl:self-start">
          {selected ? (
            <HealthPanel provider={selected} onClose={() => setSelectedCode(null)} />
          ) : (
            <Card>
              <Empty icon={<Activity className="h-6 w-6" aria-hidden />} title={t("empty.selectTitle")} hint={t("empty.selectHint")} />
            </Card>
          )}
          <RoutingLeaderboard />
        </div>
      </div>
    </div>
  );
}

// ------------------------------------------------------------------ provider card
function ProviderCard({ provider: p, selected, canManage, onSelect }: {
  provider: Provider; selected: boolean; canManage: boolean; onSelect: () => void;
}) {
  const t = useTranslations("providers.card");
  const label = useEnumLabel();
  const typeLabel = useTypeLabel();
  const { health } = p;
  const num = (chunks: React.ReactNode) => <span className="text-foreground tabular-nums">{chunks}</span>;
  return (
    <Card
      onClick={onSelect}
      className={cn(
        "h-full cursor-pointer transition-all hover:border-jade-500/40",
        selected && "ring-2 ring-jade-500/60",
        !p.active && "opacity-60",
      )}
    >
      <CardBody className="space-y-4">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onSelect();
              }}
              aria-pressed={selected}
              aria-label={t("showHistory", { name: p.name })}
              className="flex cursor-pointer items-center gap-2 text-start focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-jade-400/60 rounded"
            >
              <HealthDot status={health.status} />
              <span className="truncate font-display font-semibold">{p.name}</span>
            </button>
            <p className="mt-0.5 text-xs text-muted">
              <span className="font-mono" dir="ltr">{p.code}</span> · {typeLabel(p.type)}{p.region && <> · <span dir="ltr">{p.region}</span></>}
            </p>
          </div>
          <div className="flex shrink-0 flex-col items-end gap-1">
            <Badge tone={p.active ? "jade" : "gray"} dot>{p.active ? t("active") : t("inactive")}</Badge>
            <span className={cn("text-[11px] font-medium", healthTone[health.status])}>{label("health", health.status)}</span>
          </div>
        </div>

        <SlaBar
          label={t("successRate")}
          value={health.successRate}
          display={formatPercent(health.successRate, 2)}
          target={p.slaSuccessRate}
          targetDisplay={t("sla", { value: formatPercent(p.slaSuccessRate, 1) })}
          domain={[Math.min(80, (health.successRate ?? 100) - 2), 100]}
          ok={health.successRate === undefined || health.successRate >= p.slaSuccessRate}
        />
        <SlaBar
          label={t("p95Latency")}
          value={health.p95LatencyMs}
          display={health.p95LatencyMs !== undefined ? t("ms", { value: formatNumber(health.p95LatencyMs) }) : "—"}
          target={p.slaLatencyMs}
          targetDisplay={t("sla", { value: t("ms", { value: formatNumber(p.slaLatencyMs) }) })}
          domain={[0, Math.max(p.slaLatencyMs * 2, health.p95LatencyMs ?? 0)]}
          ok={health.p95LatencyMs === undefined || health.p95LatencyMs <= p.slaLatencyMs}
        />

        <div className="flex items-center justify-between gap-3 border-t border-border pt-3 text-xs text-muted">
          <span>{t.rich("payments", { count: formatNumber(health.volume, true), n: num })}</span>
          <span>{t.rich("bps", { value: formatNumber(p.costBps), n: num })}</span>
          {health.observedAt && <span title={formatDateTime(health.observedAt)}>{timeAgo(health.observedAt)}</span>}
          {canManage && <ActiveToggle provider={p} />}
        </div>
      </CardBody>
    </Card>
  );
}

/** Horizontal bar with an SLA target marker. */
function SlaBar({ label, value, display, target, targetDisplay, domain, ok }: {
  label: string; value?: number; display: string; target: number; targetDisplay: string; domain: [number, number]; ok: boolean;
}) {
  const [lo, hi] = domain;
  const pos = (v: number) => Math.max(0, Math.min(100, ((v - lo) / Math.max(hi - lo, 1)) * 100));
  return (
    <div>
      <div className="mb-1 flex items-baseline justify-between text-xs">
        <span className="text-muted">{label}</span>
        <span>
          <span className={cn("font-medium tabular-nums ltr-nums", value === undefined ? "text-muted" : ok ? "text-jade-400" : "text-danger")}>{display}</span>
          <span className="ms-1.5 text-muted">{targetDisplay}</span>
        </span>
      </div>
      <div className="relative h-1.5 rounded-full bg-surface-2" role="img" aria-label={`${label} ${display}, ${targetDisplay}`}>
        {value !== undefined && (
          <div className={cn("h-1.5 rounded-full", ok ? "bg-jade-500" : "bg-danger")} style={{ width: `${pos(value)}%` }} />
        )}
        <span className="absolute -top-0.5 h-2.5 w-0.5 rounded bg-foreground/70" style={{ insetInlineStart: `${pos(target)}%` }} />
      </div>
    </div>
  );
}

function ActiveToggle({ provider }: { provider: Provider }) {
  const t = useTranslations("providers.card");
  const qc = useQueryClient();
  const toggle = useMutation({
    mutationFn: () => providersApi.setActive(provider.code, !provider.active),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["providers"] });
      qc.invalidateQueries({ queryKey: ["ai", "insights"] });
      notify.success(provider.active ? t("deactivated", { name: provider.name }) : t("activated", { name: provider.name }));
    },
    onError: (e) => notify.error(e),
  });
  const run = async () => {
    if (provider.active) {
      const ok = await confirmAction({
        title: t("deactivateTitle", { name: provider.name }),
        description: t("deactivateDescription"),
        confirmLabel: t("deactivate"),
        tone: "danger",
      });
      if (!ok) return;
    }
    toggle.mutate();
  };
  return (
    <Button
      variant={provider.active ? "ghost" : "outline"}
      size="sm"
      loading={toggle.isPending}
      onClick={(e) => {
        e.stopPropagation();
        void run();
      }}
      aria-label={provider.active ? t("deactivateLabel", { name: provider.name }) : t("activateLabel", { name: provider.name })}
    >
      <Power className="h-3.5 w-3.5" aria-hidden /> {provider.active ? t("deactivate") : t("activate")}
    </Button>
  );
}

// ------------------------------------------------------------------ health history
function HealthPanel({ provider, onClose }: { provider: Provider; onClose: () => void }) {
  const t = useTranslations("providers.health");
  const history = useQuery({
    queryKey: ["providers", provider.code, "health"],
    queryFn: () => providersApi.health(provider.code, 24),
  });

  const successName = t("successRate");
  const latencyName = t("p95Latency");
  const slaName = t("sla");
  const percentAxis = t("percentAxis");
  const msAxis = t("msAxis");

  const option = useMemo<EChartsOption | null>(() => {
    if (!history.data?.length) return null;
    const points = [...history.data].sort((a, b) => a.windowEnd.localeCompare(b.windowEnd));
    return {
      tooltip: { trigger: "axis" },
      legend: { data: [successName, latencyName] },
      grid: { left: 8, right: 8, top: 32, bottom: 8, containLabel: true },
      xAxis: { type: "time", splitLine: { show: false } },
      yAxis: [
        { type: "value", name: percentAxis, min: (v) => Math.floor(Math.min(v.min, provider.slaSuccessRate) - 1), max: 100 },
        { type: "value", name: msAxis, splitLine: { show: false } },
      ],
      series: [
        {
          name: successName,
          type: "line",
          smooth: true,
          showSymbol: false,
          data: points.map((h) => [h.windowEnd, h.successRate]),
          lineStyle: { width: 2 },
          areaStyle: { opacity: 0.08 },
          markLine: {
            silent: true,
            symbol: "none",
            label: { formatter: slaName, color: palette[0] },
            lineStyle: { type: "dashed", color: palette[0], opacity: 0.6 },
            data: [{ yAxis: provider.slaSuccessRate }],
          },
        },
        {
          name: latencyName,
          type: "line",
          yAxisIndex: 1,
          smooth: true,
          showSymbol: false,
          data: points.map((h) => [h.windowEnd, h.p95LatencyMs]),
          lineStyle: { width: 2 },
          markLine: {
            silent: true,
            symbol: "none",
            label: { formatter: slaName, color: palette[1] },
            lineStyle: { type: "dashed", color: palette[1], opacity: 0.6 },
            data: [{ yAxis: provider.slaLatencyMs }],
          },
        },
      ],
    };
  }, [history.data, provider.slaSuccessRate, provider.slaLatencyMs, successName, latencyName, slaName, percentAxis, msAxis]);

  return (
    <Card>
      <CardHeader
        title={provider.name}
        subtitle={t("subtitle")}
        icon={<Server className="h-4 w-4" aria-hidden />}
        actions={<Button variant="ghost" size="sm" onClick={onClose}>{t("close")}</Button>}
      />
      <CardBody>
        {history.isPending && <Skeleton className="h-[260px] w-full" />}
        {history.isError && <ErrorNote message={errorMessage(history.error)} />}
        {history.data && !option && <Empty title={t("empty")} hint={t("emptyHint")} />}
        {option && (
          <EChart
            option={option}
            height={260}
            label={t("chartLabel", {
              name: provider.name,
              success: formatPercent(provider.slaSuccessRate, 1),
              latency: `${formatNumber(provider.slaLatencyMs)} ${msAxis}`,
            })}
          />
        )}
      </CardBody>
    </Card>
  );
}

// ------------------------------------------------------------------ routing leaderboard
function RoutingLeaderboard() {
  const t = useTranslations("providers.routing");
  const tc = useTranslations("providers.card");
  const insights = useQuery({ queryKey: ["ai", "insights"], queryFn: aiApi.insights, refetchInterval: 60_000 });
  const routing: RoutingRanking[] = insights.data?.routing ?? [];
  const top = Math.max(...routing.map((r) => r.score), 1);

  return (
    <Card>
      <CardHeader
        title={t("title")}
        subtitle={t("subtitle")}
        icon={<Route className="h-4 w-4" aria-hidden />}
        actions={insights.data && <Badge tone="jade">{insights.data.engine}</Badge>}
      />
      <CardBody>
        {insights.isPending && (
          <div className="space-y-3">{Array.from({ length: 4 }, (_, i) => <Skeleton key={i} className="h-12" />)}</div>
        )}
        {insights.isError && <ErrorNote message={errorMessage(insights.error)} />}
        {insights.data && routing.length === 0 && <Empty title={t("empty")} hint={t("emptyHint")} />}
        {routing.length > 0 && (
          <ol className="space-y-3">
            {routing.map((r, i) => (
              <li key={r.code} className="space-y-1">
                <div className="flex items-center justify-between gap-2 text-sm">
                  <span className="flex min-w-0 items-center gap-2">
                    <span
                      className={cn(
                        "flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-xs font-semibold",
                        i === 0 ? "bg-jade-600 text-white" : "bg-surface-2 text-muted",
                      )}
                      role="img"
                      aria-label={t("rank", { rank: i + 1 })}
                    >
                      {i === 0 ? <Trophy className="h-3.5 w-3.5" aria-hidden /> : formatNumber(i + 1)}
                    </span>
                    <span className="truncate font-medium">{r.name}</span>
                  </span>
                  <span className="font-display font-semibold tabular-nums text-jade-400" title={t("score", { score: formatNumber(r.score) })}>
                    {formatNumber(Math.round(r.score * 10) / 10)}
                  </span>
                </div>
                <div className="h-1.5 rounded-full bg-surface-2" aria-hidden>
                  <div className="h-1.5 rounded-full bg-gradient-to-r rtl:bg-gradient-to-l from-jade-600 to-jade-400" style={{ width: `${(r.score / top) * 100}%` }} />
                </div>
                <p className="text-xs text-muted">
                  {t("details", {
                    rate: formatPercent(r.successRate, 1),
                    latency: tc("ms", { value: formatNumber(r.p95LatencyMs) }),
                    cost: formatNumber(r.costBps),
                    rationale: r.rationale,
                  })}
                </p>
              </li>
            ))}
          </ol>
        )}
      </CardBody>
    </Card>
  );
}

// ------------------------------------------------------------------ add provider
interface ProviderForm { code: string; name: string; type: ProviderType; region: string; slaLatencyMs: string; slaSuccessRate: string; costBps: string }

const EMPTY_FORM: ProviderForm = {
  code: "", name: "", type: "CARD_ACQUIRER", region: "", slaLatencyMs: "1500", slaSuccessRate: "97", costBps: "25",
};

type InvalidKey = "code" | "name" | "latency" | "successRate" | "cost";

function toInput(f: ProviderForm): ProviderInput | InvalidKey {
  const slaLatencyMs = Number(f.slaLatencyMs);
  const slaSuccessRate = Number(f.slaSuccessRate);
  const costBps = Number(f.costBps);
  if (!/^[A-Z0-9_-]{2,40}$/.test(f.code.trim().toUpperCase())) return "code";
  if (!f.name.trim()) return "name";
  if (!Number.isInteger(slaLatencyMs) || slaLatencyMs <= 0) return "latency";
  if (!(slaSuccessRate > 0 && slaSuccessRate <= 100)) return "successRate";
  if (!(costBps >= 0)) return "cost";
  return {
    code: f.code.trim().toUpperCase(), name: f.name.trim(), type: f.type, region: f.region.trim() || undefined,
    slaLatencyMs, slaSuccessRate, costBps,
  };
}

function AddProviderDialog() {
  const t = useTranslations("providers.add");
  const tc = useTranslations("common.actions");
  const typeLabel = useTypeLabel();
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState<ProviderForm>(EMPTY_FORM);
  const [invalid, setInvalid] = useState<InvalidKey | null>(null);
  const create = useMutation({
    mutationFn: (input: ProviderInput) => providersApi.create(input),
    onSuccess: (_, input) => {
      qc.invalidateQueries({ queryKey: ["providers"] });
      qc.invalidateQueries({ queryKey: ["ai", "insights"] });
      setOpen(false);
      notify.success(t("created", { name: input.name }));
    },
  });

  const show = () => {
    setForm(EMPTY_FORM);
    setInvalid(null);
    create.reset();
    setOpen(true);
  };

  const errorFor: Record<InvalidKey, keyof ProviderForm> = {
    code: "code", name: "name", latency: "slaLatencyMs", successRate: "slaSuccessRate", cost: "costBps",
  };

  const field = (key: keyof ProviderForm) => ({
    id: `provider-${key}`,
    value: form[key],
    onChange: (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setForm((f) => ({ ...f, [key]: e.target.value })),
    "aria-invalid": invalid !== null && errorFor[invalid] === key ? true : undefined,
    "aria-describedby": invalid !== null && errorFor[invalid] === key ? "provider-form-error" : undefined,
  });

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    const input = toInput(form);
    if (typeof input === "string") {
      setInvalid(input);
      return;
    }
    setInvalid(null);
    create.mutate(input);
  };

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button onClick={show}><Plus className="h-4 w-4" aria-hidden /> {t("button")}</Button>
      <DialogContent title={t("title")} description={t("description")}>
        <form onSubmit={submit} className="space-y-4" noValidate>
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <Label htmlFor="provider-code">{t("code")}</Label>
              <Input {...field("code")} placeholder="ADYEN_EU" className="font-mono uppercase" dir="ltr" required aria-required />
            </div>
            <div>
              <Label htmlFor="provider-name">{t("name")}</Label>
              <Input {...field("name")} placeholder={t("namePlaceholder")} required aria-required />
            </div>
            <div>
              <Label htmlFor="provider-type">{t("type")}</Label>
              <Select {...field("type")} className="w-full">
                {PROVIDER_TYPES.map((pt) => <option key={pt} value={pt}>{typeLabel(pt)}</option>)}
              </Select>
            </div>
            <div>
              <Label htmlFor="provider-region">{t("region")}</Label>
              <Input {...field("region")} placeholder={t("regionPlaceholder")} dir="ltr" />
            </div>
            <div>
              <Label htmlFor="provider-slaLatencyMs">{t("slaLatency")}</Label>
              <Input {...field("slaLatencyMs")} type="number" min={1} step={1} inputMode="numeric" dir="ltr" required aria-required />
            </div>
            <div>
              <Label htmlFor="provider-slaSuccessRate">{t("slaSuccessRate")}</Label>
              <Input {...field("slaSuccessRate")} type="number" min={0} max={100} step={0.01} inputMode="decimal" dir="ltr" required aria-required />
            </div>
            <div>
              <Label htmlFor="provider-costBps">{t("cost")}</Label>
              <Input {...field("costBps")} type="number" min={0} step={0.01} inputMode="decimal" dir="ltr" required aria-required />
            </div>
          </div>
          <div id="provider-form-error" role="alert">
            <ErrorNote message={invalid ? t(`invalid.${invalid}`) : create.isError ? errorMessage(create.error) : null} />
          </div>
          <div className="flex justify-end gap-2">
            <DialogClose asChild>
              <Button type="button" variant="ghost">{tc("cancel")}</Button>
            </DialogClose>
            <Button type="submit" loading={create.isPending}>{t("create")}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
