"use client";

import { useState } from "react";
import Link from "next/link";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ArrowUpRight, ChevronLeft, ChevronRight, CircleCheck, Eye, Gauge, Plus, Search, Server, ShieldAlert, Siren, Sparkles, Timer,
  TimerOff,
} from "lucide-react";
import { incidentsApi, providersApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { formatDateTime, formatReporting, formatNumber, formatPercent, timeAgo } from "@/lib/utils";
import { notify } from "@/lib/toast";
import {
  Badge, Button, Card, CardBody, Empty, ErrorNote, Input, Label, PageHeader, Segmented, Select, Skeleton, Textarea,
} from "@/components/ui/primitives";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { GenericStatusBadge, SeverityBadge } from "@/components/ui/status";
import { EscalationBadge, SlaBadge } from "@/components/incidents/sla";
import { useEnumLabel } from "@/components/ui/enum-label";
import { useSort } from "@/components/ui/sort";
import type { Incident, IncidentStatus, Severity } from "@/types/api";

type StatusFilter = IncidentStatus | "ALL";
type SortOption = "newest" | "oldest" | "severity" | "status" | "slaUrgency" | "impact";

const STATUSES: StatusFilter[] = ["ALL", "OPEN", "ACKNOWLEDGED", "INVESTIGATING", "RESOLVED"];
const SEVERITIES: Severity[] = ["CRITICAL", "HIGH", "MEDIUM", "LOW"];
const SORT_OPTIONS: SortOption[] = ["newest", "oldest", "severity", "status", "slaUrgency", "impact"];
const PAGE_SIZE = 20;

const severityRank: Record<Severity, number> = { CRITICAL: 0, HIGH: 1, MEDIUM: 2, LOW: 3 };
const statusRank: Record<IncidentStatus, number> = { OPEN: 0, ACKNOWLEDGED: 1, INVESTIGATING: 2, RESOLVED: 3 };

/** Earliest pending SLA deadline (ack first, then resolve); stopped timers sort last. */
function slaDeadline(i: Incident) {
  const sla = i.sla;
  if (!sla) return null;
  const pending = [
    sla.ackRemainingSeconds != null ? sla.ackDueAt : undefined,
    sla.resolveRemainingSeconds != null ? sla.resolveDueAt : undefined,
  ].filter((d): d is string => !!d).map((d) => new Date(d).getTime());
  return pending.length ? Math.min(...pending) : null;
}

const SORT_ACCESSORS = {
  openedAt: (i: Incident) => new Date(i.openedAt).getTime(),
  severity: (i: Incident) => severityRank[i.severity],
  status: (i: Incident) => statusRank[i.status],
  sla: slaDeadline,
  impact: (i: Incident) => i.affectedPayments,
};
type SortKey = keyof typeof SORT_ACCESSORS;
const SORT_STATES: Record<SortOption, { key: SortKey; dir: "asc" | "desc" }> = {
  newest: { key: "openedAt", dir: "desc" },
  oldest: { key: "openedAt", dir: "asc" },
  severity: { key: "severity", dir: "asc" },
  status: { key: "status", dir: "asc" },
  slaUrgency: { key: "sla", dir: "asc" },
  impact: { key: "impact", dir: "desc" },
};

export default function IncidentsPage() {
  const t = useTranslations("incidents");
  const tc = useTranslations("common");
  const label = useEnumLabel();
  const canManage = usePermission("INCIDENT_MANAGE");
  const [status, setStatus] = useState<StatusFilter>("ALL");
  const [sortOption, setSortOption] = useState<SortOption>("newest");
  const [page, setPage] = useState(0);
  const [declaring, setDeclaring] = useState(false);

  const summary = useQuery({ queryKey: ["incidents", "summary"], queryFn: incidentsApi.summary, refetchInterval: 15_000 });
  const list = useQuery({
    queryKey: ["incidents", "list", status, page],
    queryFn: () => incidentsApi.list(status === "ALL" ? undefined : status, page, PAGE_SIZE),
    refetchInterval: 15_000,
    placeholderData: (prev) => prev,
  });
  const sorted = useSort(list.data?.items, SORT_ACCESSORS, SORT_STATES.newest);

  const minutes = (value?: number) =>
    value === undefined || value === null ? "—" : t("units.minutesShort", { value: formatNumber(value) });
  const s = summary.data;
  const tiles: { key: string; label: string; title?: string; value?: string; icon: React.ReactNode }[] = [
    { key: "open", label: t("summary.open"), value: s ? formatNumber(s.open) : undefined, icon: <Siren className="h-4 w-4 text-danger" aria-hidden /> },
    { key: "ack", label: t("summary.acknowledged"), value: s ? formatNumber(s.acknowledged) : undefined, icon: <Eye className="h-4 w-4 text-warning" aria-hidden /> },
    { key: "inv", label: t("summary.investigating"), value: s ? formatNumber(s.investigating) : undefined, icon: <Search className="h-4 w-4 text-info" aria-hidden /> },
    { key: "resolved", label: t("summary.resolved30d"), value: s ? formatNumber(s.resolvedLast30Days) : undefined, icon: <CircleCheck className="h-4 w-4 text-jade-400" aria-hidden /> },
    { key: "mtta", label: t("summary.mtta"), title: t("summary.mttaTitle"), value: s ? minutes(s.meanMinutesToAcknowledge) : undefined, icon: <Timer className="h-4 w-4 text-jade-400" aria-hidden /> },
    { key: "mttr", label: t("summary.mttr"), title: t("summary.mttrTitle"), value: s ? minutes(s.meanMinutesToResolve) : undefined, icon: <Timer className="h-4 w-4 text-jade-400" aria-hidden /> },
    { key: "breached", label: t("summary.slaBreached"), value: s ? formatNumber(s.activeSlaBreaches ?? 0) : undefined, icon: <TimerOff className={s?.activeSlaBreaches ? "h-4 w-4 text-danger" : "h-4 w-4 text-muted"} aria-hidden /> },
    { key: "met", label: t("summary.slaMet"), value: s ? formatPercent(s.slaAttainmentPercent, 0) : undefined, icon: <Gauge className="h-4 w-4 text-jade-400" aria-hidden /> },
  ];
  const statusOptions = STATUSES.map((v) => ({ value: v, label: v === "ALL" ? tc("states.all") : label("status", v) }));

  return (
    <div>
      <PageHeader
        title={t("page.title")}
        subtitle={t("page.subtitle")}
        actions={canManage && (
          <Button onClick={() => setDeclaring(true)}><Plus className="h-4 w-4" aria-hidden /> {t("page.declare")}</Button>
        )}
      />

      <div className="grid grid-cols-2 gap-4 md:grid-cols-4 xl:grid-cols-8">
        {tiles.map((tile) => (
          <Card key={tile.key} className="p-4">
            <div className="flex items-center justify-between gap-2 text-[11px] uppercase tracking-wider text-muted">
              {tile.title ? <abbr title={tile.title} className="no-underline">{tile.label}</abbr> : tile.label}{tile.icon}
            </div>
            {summary.isLoading ? (
              <Skeleton className="mt-3 h-7 w-14" />
            ) : (
              <p className="mt-2 font-display text-2xl font-semibold">{tile.value ?? "—"}</p>
            )}
          </Card>
        ))}
      </div>
      {summary.error && <div className="mt-3"><ErrorNote message={errorMessage(summary.error)} /></div>}

      <Card className="mt-6">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-5 py-4">
          <div role="group" aria-label={t("filters.status")}>
            <Segmented value={status} options={statusOptions} onChange={(v) => { setStatus(v); setPage(0); }} />
          </div>
          <div className="flex flex-wrap items-center gap-4">
            {list.data && (
              <span className="text-xs text-muted" aria-live="polite">
                {t("list.count", { count: list.data.totalItems, formatted: formatNumber(list.data.totalItems) })}
              </span>
            )}
            <div className="flex items-center gap-2">
              <Label htmlFor="incident-sort" className="mb-0">{t("filters.sort")}</Label>
              <Select
                id="incident-sort"
                className="h-9"
                value={sortOption}
                onChange={(e) => {
                  const next = e.target.value as SortOption;
                  setSortOption(next);
                  sorted.setSort(SORT_STATES[next]);
                }}
              >
                {SORT_OPTIONS.map((o) => <option key={o} value={o}>{t(`sort.${o}`)}</option>)}
              </Select>
            </div>
          </div>
        </div>

        <CardBody className="p-0">
          {list.error && <div className="p-5"><ErrorNote message={errorMessage(list.error)} /></div>}
          {list.isLoading ? (
            <div className="space-y-3 p-5" aria-busy="true" aria-label={tc("states.loading")}>
              {Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-16 w-full" />)}
            </div>
          ) : sorted.rows.length > 0 ? (
            <ul className="divide-y divide-border" aria-label={t("list.label")}>
              {sorted.rows.map((incident) => (
                <li key={incident.reference}>
                  <Link
                    href={`/incidents/${encodeURIComponent(incident.reference)}`}
                    className="group flex flex-col gap-3 px-5 py-4 transition-colors hover:bg-surface-2/50 md:flex-row md:items-center"
                  >
                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <SeverityBadge severity={incident.severity} />
                        <GenericStatusBadge status={incident.status} />
                        <EscalationBadge level={incident.escalationLevel} />
                        {incident.aiAnalysis && <Badge tone="brass"><Sparkles className="h-3 w-3" aria-hidden /> {t("list.aiAnalysed")}</Badge>}
                        <span className="font-mono text-[11px] text-muted" dir="ltr">{incident.reference}</span>
                      </div>
                      <p className="mt-1.5 truncate font-medium group-hover:text-jade-400" dir="auto">{incident.title}</p>
                      <div className="mt-1 flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted">
                        {incident.providerCode && (
                          <span className="inline-flex items-center gap-1">
                            <Server className="h-3 w-3" role="img" aria-label={t("list.provider")} /><span dir="ltr">{incident.providerCode}</span>
                          </span>
                        )}
                        <span title={formatDateTime(incident.openedAt)}>{t("list.opened", { time: timeAgo(incident.openedAt) })}</span>
                      </div>
                    </div>
                    <div className="flex items-center gap-6 text-end">
                      <div className="min-w-32">
                        <SlaBadge incident={incident} />
                        <p className="mt-0.5 text-[10px] uppercase tracking-wider text-muted">{t("list.sla")}</p>
                      </div>
                      <div>
                        <p className="font-display text-sm font-semibold">{formatNumber(incident.affectedPayments)}</p>
                        <p className="text-[10px] uppercase tracking-wider text-muted">{t("list.payments")}</p>
                      </div>
                      <div>
                        <p className="font-display text-sm font-semibold ltr-nums">{formatReporting(incident.affectedAmount, true)}</p>
                        <p className="text-[10px] uppercase tracking-wider text-muted">{t("list.atRisk")}</p>
                      </div>
                      <ArrowUpRight className="h-4 w-4 text-muted group-hover:text-jade-400 rtl:-scale-x-100" aria-hidden />
                    </div>
                  </Link>
                </li>
              ))}
            </ul>
          ) : (
            !list.error && (
              <Empty
                icon={<ShieldAlert className="h-8 w-8" aria-hidden />}
                title={t("empty.title")}
                hint={status === "ALL" ? t("empty.hintAll") : t("empty.hintStatus", { status: label("status", status) })}
              />
            )
          )}
        </CardBody>

        {list.data && list.data.totalPages > 1 && (
          <div className="flex items-center justify-between border-t border-border px-5 py-3 text-xs text-muted">
            <span>{tc("table.page", { page: formatNumber(list.data.page + 1), pages: formatNumber(list.data.totalPages) })}</span>
            <div className="flex gap-2">
              <Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
                <ChevronLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /> {tc("actions.previous")}
              </Button>
              <Button variant="secondary" size="sm" disabled={page + 1 >= list.data.totalPages} onClick={() => setPage((p) => p + 1)}>
                {tc("actions.next")} <ChevronRight className="h-4 w-4 rtl:rotate-180" aria-hidden />
              </Button>
            </div>
          </div>
        )}
      </Card>

      {canManage && <DeclareDialog open={declaring} onOpenChange={setDeclaring} />}
    </div>
  );
}

// ---------------------------------------------------------------- declare dialog

function DeclareDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const t = useTranslations("incidents");
  const tc = useTranslations("common");
  const label = useEnumLabel();
  const router = useRouter();
  const queryClient = useQueryClient();
  const [title, setTitle] = useState("");
  const [severity, setSeverity] = useState<Severity>("HIGH");
  const [description, setDescription] = useState("");
  const [providerCode, setProviderCode] = useState("");

  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list, enabled: open, staleTime: 60_000 });
  const declare = useMutation({
    mutationFn: () => incidentsApi.declare(title.trim(), severity, description.trim() || undefined, providerCode || undefined),
    onSuccess: async (incident) => {
      notify.success(t("toast.declared", { reference: incident.reference }));
      await queryClient.invalidateQueries({ queryKey: ["incidents"] });
      setOpen(false);
      router.push(`/incidents/${encodeURIComponent(incident.reference)}`);
    },
    onError: (e) => notify.error(e, t("toast.declareFailed")),
  });

  function setOpen(next: boolean) {
    if (!next) {
      setTitle(""); setSeverity("HIGH"); setDescription(""); setProviderCode(""); declare.reset();
    }
    onOpenChange(next);
  }

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogContent title={t("declare.title")} description={t("declare.description")}>
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            if (title.trim()) declare.mutate();
          }}
        >
          <div>
            <Label htmlFor="incident-title">{t("declare.fieldTitle")}</Label>
            <Input
              id="incident-title"
              required
              aria-required="true"
              autoFocus
              dir="auto"
              maxLength={200}
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              placeholder={t("declare.titlePlaceholder")}
            />
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <Label htmlFor="incident-severity">{t("declare.severity")}</Label>
              <Select id="incident-severity" className="w-full" value={severity} onChange={(e) => setSeverity(e.target.value as Severity)}>
                {SEVERITIES.map((s) => <option key={s} value={s}>{label("severity", s)}</option>)}
              </Select>
            </div>
            <div>
              <Label htmlFor="incident-provider">{t("declare.provider")}</Label>
              <Select
                id="incident-provider"
                className="w-full"
                value={providerCode}
                onChange={(e) => setProviderCode(e.target.value)}
                disabled={providers.isLoading}
              >
                <option value="">{providers.isLoading ? tc("states.loading") : t("declare.notProviderSpecific")}</option>
                {providers.data?.map((p) => <option key={p.code} value={p.code}>{p.name} ({p.code})</option>)}
              </Select>
            </div>
          </div>
          <div>
            <Label htmlFor="incident-description">{t("declare.fieldDescription")}</Label>
            <Textarea
              id="incident-description"
              dir="auto"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder={t("declare.descriptionPlaceholder")}
            />
          </div>
          <ErrorNote message={declare.error ? errorMessage(declare.error) : providers.error ? errorMessage(providers.error) : null} />
          <div className="flex justify-end gap-2">
            <Button type="button" variant="ghost" onClick={() => setOpen(false)}>{tc("actions.cancel")}</Button>
            <Button type="submit" loading={declare.isPending} disabled={!title.trim()}>
              <Siren className="h-4 w-4" aria-hidden /> {t("declare.submit")}
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
