"use client";

import { useState } from "react";
import Link from "next/link";
import { useTranslations } from "next-intl";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  BellRing, Check, ChevronLeft, ChevronRight, CircleCheck, Clock, CreditCard, Eye, Gauge, Server, Siren, Sparkles,
} from "lucide-react";
import { alertsApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { cn, formatDateTime, formatNumber, humanize, timeAgo } from "@/lib/utils";
import { notify } from "@/lib/toast";
import {
  Badge, Button, Card, CardBody, Empty, ErrorNote, Label, PageHeader, Segmented, Select, Skeleton, Textarea,
} from "@/components/ui/primitives";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { GenericStatusBadge, SeverityBadge } from "@/components/ui/status";
import { useEnumLabel } from "@/components/ui/enum-label";
import { confirmAction } from "@/components/ui/confirm";
import { useSort } from "@/components/ui/sort";
import type { Alert, AlertStatus, Severity } from "@/types/api";

type StatusFilter = AlertStatus | "ALL";
type SeverityFilter = Severity | "ALL";
type SortOption = "newest" | "oldest" | "severity" | "status" | "lastSeen";

const STATUSES: StatusFilter[] = ["ALL", "OPEN", "ACKNOWLEDGED", "RESOLVED"];
const SEVERITIES: Severity[] = ["CRITICAL", "HIGH", "MEDIUM", "LOW"];
const SORT_OPTIONS: SortOption[] = ["newest", "oldest", "severity", "status", "lastSeen"];
const PAGE_SIZE = 20;

const severityRank: Record<Severity, number> = { CRITICAL: 0, HIGH: 1, MEDIUM: 2, LOW: 3 };
const statusRank: Record<AlertStatus, number> = { OPEN: 0, ACKNOWLEDGED: 1, RESOLVED: 2 };
const time = (iso?: string) => (iso ? new Date(iso).getTime() : null);

const SORT_ACCESSORS = {
  detectedAt: (a: Alert) => time(a.detectedAt),
  severity: (a: Alert) => severityRank[a.severity],
  status: (a: Alert) => statusRank[a.status],
  lastSeen: (a: Alert) => time(a.lastSeenAt),
};
type SortKey = keyof typeof SORT_ACCESSORS;
const SORT_STATES: Record<SortOption, { key: SortKey; dir: "asc" | "desc" }> = {
  newest: { key: "detectedAt", dir: "desc" },
  oldest: { key: "detectedAt", dir: "asc" },
  severity: { key: "severity", dir: "asc" },
  status: { key: "status", dir: "asc" },
  lastSeen: { key: "lastSeen", dir: "desc" },
};

const severityBar: Record<Severity, string> = {
  CRITICAL: "bg-danger", HIGH: "bg-danger/70", MEDIUM: "bg-warning", LOW: "bg-ink-400",
};

/** Translated alert type (rule code), falling back to the humanised value for unknown codes. */
function useAlertTypeLabel() {
  const t = useTranslations("alerts.types");
  return (type: string) => (t.has(type) ? t(type) : humanize(type));
}

export default function AlertsPage() {
  const t = useTranslations("alerts");
  const tc = useTranslations("common");
  const label = useEnumLabel();
  const [status, setStatus] = useState<StatusFilter>("OPEN");
  const [severity, setSeverity] = useState<SeverityFilter>("ALL");
  const [sortOption, setSortOption] = useState<SortOption>("newest");
  const [page, setPage] = useState(0);
  const [resolving, setResolving] = useState<Alert | null>(null);

  const summary = useQuery({ queryKey: ["alerts", "summary"], queryFn: alertsApi.summary, refetchInterval: 15_000 });
  const list = useQuery({
    queryKey: ["alerts", "list", status, severity, page],
    queryFn: () => alertsApi.list(status === "ALL" ? undefined : status, severity === "ALL" ? undefined : severity, page, PAGE_SIZE),
    refetchInterval: 15_000,
    placeholderData: (prev) => prev,
  });
  const sorted = useSort(list.data?.items, SORT_ACCESSORS, SORT_STATES.newest);

  const resetPage = () => setPage(0);
  const statusOptions = STATUSES.map((s) => ({ value: s, label: s === "ALL" ? tc("states.all") : label("status", s) }));

  return (
    <div>
      <PageHeader title={t("page.title")} subtitle={t("page.subtitle")} />

      <SummaryTiles
        loading={summary.isLoading}
        open={summary.data?.open}
        acknowledged={summary.data?.acknowledged}
        resolved={summary.data?.resolvedLast24h}
        bySeverity={summary.data?.openBySeverity}
      />
      {summary.error && <div className="mt-3"><ErrorNote message={errorMessage(summary.error)} /></div>}

      <Card className="mt-6">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-5 py-4">
          <div role="group" aria-label={t("filters.status")}>
            <Segmented value={status} options={statusOptions} onChange={(v) => { setStatus(v); resetPage(); }} />
          </div>
          <div className="flex flex-wrap items-center gap-4">
            <div className="flex items-center gap-2">
              <Label htmlFor="severity" className="mb-0">{t("filters.severity")}</Label>
              <Select
                id="severity"
                value={severity}
                onChange={(e) => { setSeverity(e.target.value as SeverityFilter); resetPage(); }}
                className="h-9"
              >
                <option value="ALL">{t("filters.allSeverities")}</option>
                {SEVERITIES.map((s) => <option key={s} value={s}>{label("severity", s)}</option>)}
              </Select>
            </div>
            <div className="flex items-center gap-2">
              <Label htmlFor="alert-sort" className="mb-0">{t("filters.sort")}</Label>
              <Select
                id="alert-sort"
                value={sortOption}
                onChange={(e) => {
                  const next = e.target.value as SortOption;
                  setSortOption(next);
                  sorted.setSort(SORT_STATES[next]);
                }}
                className="h-9"
              >
                {SORT_OPTIONS.map((o) => <option key={o} value={o}>{t(`sort.${o}`)}</option>)}
              </Select>
            </div>
          </div>
        </div>

        <CardBody className="space-y-3">
          {list.error && <ErrorNote message={errorMessage(list.error)} />}
          {list.isLoading ? (
            <div className="space-y-3" aria-busy="true" aria-label={tc("states.loading")}>
              {Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-28 w-full" />)}
            </div>
          ) : sorted.rows.length > 0 ? (
            <ul className="space-y-3" aria-label={t("list.label")}>
              {sorted.rows.map((alert) => (
                <li key={alert.reference}>
                  <AlertRow alert={alert} onResolve={() => setResolving(alert)} />
                </li>
              ))}
            </ul>
          ) : (
            !list.error && (
              <Empty
                icon={<CircleCheck className="h-8 w-8" aria-hidden />}
                title={t("empty.title")}
                hint={t("empty.hint")}
              />
            )
          )}
        </CardBody>

        {list.data && list.data.totalPages > 1 && (
          <div className="flex items-center justify-between border-t border-border px-5 py-3 text-xs text-muted">
            <span>
              {tc("table.page", { page: formatNumber(list.data.page + 1), pages: formatNumber(list.data.totalPages) })}
              {" · "}
              {t("list.count", { count: list.data.totalItems, formatted: formatNumber(list.data.totalItems) })}
            </span>
            <div className="flex gap-2">
              <Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
                <ChevronLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /> {tc("actions.previous")}
              </Button>
              <Button
                variant="secondary"
                size="sm"
                disabled={page + 1 >= list.data.totalPages}
                onClick={() => setPage((p) => p + 1)}
              >
                {tc("actions.next")} <ChevronRight className="h-4 w-4 rtl:rotate-180" aria-hidden />
              </Button>
            </div>
          </div>
        )}
      </Card>

      <ResolveDialog alert={resolving} onClose={() => setResolving(null)} />
    </div>
  );
}

// ---------------------------------------------------------------- summary

function SummaryTiles({ loading, open, acknowledged, resolved, bySeverity }: {
  loading: boolean; open?: number; acknowledged?: number; resolved?: number; bySeverity?: Record<Severity, number>;
}) {
  const t = useTranslations("alerts.summary");
  const label = useEnumLabel();
  const tiles = [
    { key: "open", label: t("open"), value: open, icon: <Siren className="h-4 w-4" aria-hidden />, accent: "text-danger" },
    { key: "ack", label: t("acknowledged"), value: acknowledged, icon: <Eye className="h-4 w-4" aria-hidden />, accent: "text-warning" },
    { key: "resolved", label: t("resolved24h"), value: resolved, icon: <CircleCheck className="h-4 w-4" aria-hidden />, accent: "text-jade-400" },
  ];
  return (
    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      {tiles.map((tile) => (
        <Card key={tile.key} className="p-5">
          <div className="flex items-center justify-between text-xs uppercase tracking-wider text-muted">
            {tile.label}
            <span className={tile.accent}>{tile.icon}</span>
          </div>
          {loading ? (
            <Skeleton className="mt-3 h-8 w-16" />
          ) : (
            <p className="mt-2 font-display text-3xl font-semibold">{formatNumber(tile.value ?? 0)}</p>
          )}
        </Card>
      ))}
      <Card className="p-5">
        <div className="text-xs uppercase tracking-wider text-muted">{t("openBySeverity")}</div>
        {loading ? (
          <Skeleton className="mt-3 h-8 w-full" />
        ) : (
          <div className="mt-3 grid grid-cols-4 gap-2">
            {SEVERITIES.map((s) => (
              <div key={s} className="text-center">
                <div className={cn("mx-auto mb-1 h-1 w-full rounded-full", severityBar[s])} aria-hidden />
                <p className="font-display text-lg font-semibold">{formatNumber(bySeverity?.[s] ?? 0)}</p>
                <p className="text-[10px] uppercase tracking-wider text-muted">{label("severity", s)}</p>
              </div>
            ))}
          </div>
        )}
      </Card>
    </div>
  );
}

// ---------------------------------------------------------------- row

const actorTag = (chunks: React.ReactNode) => <bdi className="text-foreground">{chunks}</bdi>;

function AlertRow({ alert, onResolve }: { alert: Alert; onResolve: () => void }) {
  const t = useTranslations("alerts");
  const typeLabel = useAlertTypeLabel();
  const canManage = usePermission("ALERT_MANAGE");
  const queryClient = useQueryClient();
  const acknowledge = useMutation({
    mutationFn: () => alertsApi.acknowledge(alert.reference),
    onSuccess: async () => {
      notify.success(t("toast.acknowledged", { reference: alert.reference }));
      await queryClient.invalidateQueries({ queryKey: ["alerts"] });
    },
    onError: (e) => notify.error(e, t("toast.acknowledgeFailed")),
  });

  return (
    <article
      aria-labelledby={`alert-${alert.reference}-title`}
      className="relative overflow-hidden rounded-xl border border-border bg-surface/60 p-4 ps-5 transition-colors hover:border-jade-500/30"
    >
      <span className={cn("absolute inset-y-0 start-0 w-1", severityBar[alert.severity])} aria-hidden />
      <div className="flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <SeverityBadge severity={alert.severity} />
            <GenericStatusBadge status={alert.status} />
            {alert.source === "AI" ? (
              <Badge tone="brass"><Sparkles className="h-3 w-3" aria-hidden /> {t("list.aiDetected")}</Badge>
            ) : (
              <Badge tone="ink">{t("list.rule")}</Badge>
            )}
            <span className="font-mono text-[11px] text-muted" dir="ltr">{alert.reference}</span>
            <span className="text-[11px] text-muted">· {typeLabel(alert.type)}</span>
          </div>
          <h3 id={`alert-${alert.reference}-title`} className="mt-2 font-medium" dir="auto">{alert.title}</h3>
          {alert.description && <p className="mt-1 text-sm text-muted" dir="auto">{alert.description}</p>}

          <div className="mt-3 flex flex-wrap gap-x-5 gap-y-1.5 text-xs text-muted">
            {alert.providerCode && (
              <span className="inline-flex items-center gap-1.5" >
                <Server className="h-3.5 w-3.5" role="img" aria-label={t("list.provider")} />
                <span dir="ltr">{alert.providerCode}</span>
              </span>
            )}
            {alert.paymentReference && (
              <Link
                href={`/payments/${encodeURIComponent(alert.paymentReference)}`}
                className="inline-flex items-center gap-1.5 text-jade-400 hover:underline"
                aria-label={t("list.payment", { reference: alert.paymentReference })}
              >
                <CreditCard className="h-3.5 w-3.5" aria-hidden /><span dir="ltr">{alert.paymentReference}</span>
              </Link>
            )}
            {alert.incidentReference && (
              <Link
                href={`/incidents/${encodeURIComponent(alert.incidentReference)}`}
                className="inline-flex items-center gap-1.5 text-jade-400 hover:underline"
                aria-label={t("list.incident", { reference: alert.incidentReference })}
              >
                <BellRing className="h-3.5 w-3.5" aria-hidden /><span dir="ltr">{alert.incidentReference}</span>
              </Link>
            )}
            {alert.metricValue !== undefined && alert.metricValue !== null && (
              <span className="inline-flex items-center gap-1.5">
                <Gauge className="h-3.5 w-3.5" aria-hidden />
                <span className="font-mono text-foreground ltr-nums">{formatNumber(alert.metricValue)}</span>
                {alert.threshold !== undefined && alert.threshold !== null && (
                  <>{t("list.metricVsThreshold")} <span className="font-mono ltr-nums">{formatNumber(alert.threshold)}</span></>
                )}
              </span>
            )}
            <span className="inline-flex items-center gap-1.5" title={formatDateTime(alert.detectedAt)}>
              <Clock className="h-3.5 w-3.5" aria-hidden />{t("list.detected", { time: timeAgo(alert.detectedAt) })}
            </span>
            <span title={formatDateTime(alert.lastSeenAt)}>{t("list.lastSeen", { time: timeAgo(alert.lastSeenAt) })}</span>
          </div>

          {alert.status === "RESOLVED" && (
            <p className="mt-2 text-xs text-muted">
              {alert.resolvedBy
                ? t.rich("list.resolvedBy", { time: timeAgo(alert.resolvedAt), actor: alert.resolvedBy, name: actorTag })
                : t("list.resolved", { time: timeAgo(alert.resolvedAt) })}
              {alert.resolutionNote && <> — <span className="text-foreground" dir="auto">{alert.resolutionNote}</span></>}
            </p>
          )}
          {alert.status === "ACKNOWLEDGED" && alert.acknowledgedBy && (
            <p className="mt-2 text-xs text-muted">
              {t.rich("list.acknowledgedBy", { actor: alert.acknowledgedBy, time: timeAgo(alert.acknowledgedAt), name: actorTag })}
            </p>
          )}
        </div>

        {canManage && alert.status !== "RESOLVED" && (
          <div className="flex shrink-0 gap-2">
            {alert.status === "OPEN" && (
              <Button variant="secondary" size="sm" loading={acknowledge.isPending} onClick={() => acknowledge.mutate()}>
                <Check className="h-4 w-4" aria-hidden /> {t("actions.acknowledge")}
              </Button>
            )}
            <Button variant="outline" size="sm" onClick={onResolve}>
              <CircleCheck className="h-4 w-4" aria-hidden /> {t("actions.resolve")}
            </Button>
          </div>
        )}
      </div>
    </article>
  );
}

// ---------------------------------------------------------------- resolve dialog

function ResolveDialog({ alert, onClose }: { alert: Alert | null; onClose: () => void }) {
  const t = useTranslations("alerts");
  const tc = useTranslations("common.actions");
  const [note, setNote] = useState("");
  const queryClient = useQueryClient();
  const resolve = useMutation({
    mutationFn: ({ reference, note }: { reference: string; note: string }) => alertsApi.resolve(reference, note),
    onSuccess: async (_data, { reference }) => {
      notify.success(t("toast.resolved", { reference }));
      await queryClient.invalidateQueries({ queryKey: ["alerts"] });
      close();
    },
    onError: (e) => notify.error(e, t("toast.resolveFailed")),
  });

  function close() {
    setNote("");
    resolve.reset();
    onClose();
  }

  async function submit(target: Alert) {
    const text = note.trim();
    if (!text) return;
    const ok = await confirmAction({
      title: t("dialogs.confirmResolveTitle", { reference: target.reference }),
      description: t("dialogs.confirmResolveDescription"),
      confirmLabel: t("actions.resolveAlert"),
    });
    if (ok) resolve.mutate({ reference: target.reference, note: text });
  }

  return (
    <Dialog open={!!alert} onOpenChange={(open) => !open && close()}>
      {alert && (
        <DialogContent title={t("dialogs.resolveTitle")} description={`${alert.reference} · ${alert.title}`}>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void submit(alert);
            }}
            className="space-y-4"
          >
            <div>
              <Label htmlFor="resolution-note">{t("dialogs.resolutionNote")}</Label>
              <Textarea
                id="resolution-note"
                required
                aria-required="true"
                autoFocus
                dir="auto"
                value={note}
                onChange={(e) => setNote(e.target.value)}
                placeholder={t("dialogs.resolutionPlaceholder")}
                aria-describedby={resolve.error ? "resolution-error" : undefined}
              />
            </div>
            <div id="resolution-error"><ErrorNote message={resolve.error ? errorMessage(resolve.error) : null} /></div>
            <div className="flex justify-end gap-2">
              <Button type="button" variant="ghost" onClick={close}>{tc("cancel")}</Button>
              <Button type="submit" loading={resolve.isPending} disabled={!note.trim()}>{t("actions.resolveAlert")}</Button>
            </div>
          </form>
        </DialogContent>
      )}
    </Dialog>
  );
}
