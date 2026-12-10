"use client";

import { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ArrowLeft, BellRing, Bot, Brain, Check, CircleCheck, CircleDot, FileText, Flame, Link2, Loader2, MessageSquare, RefreshCw, Search, Server,
  ShieldAlert, Sparkles, Timer, TimerOff, TrendingUp,
} from "lucide-react";
import { aiApi, incidentsApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { cn, formatDateTime, formatReporting, formatNumber, humanize, timeAgo } from "@/lib/utils";
import { notify } from "@/lib/toast";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Label, Segmented, Select, Skeleton, Textarea,
} from "@/components/ui/primitives";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { GenericStatusBadge, SeverityBadge } from "@/components/ui/status";
import { EscalationBadge, SlaChip } from "@/components/incidents/sla";
import { PostmortemSection } from "@/components/incidents/postmortem-editor";
import { useEnumLabel } from "@/components/ui/enum-label";
import { confirmAction } from "@/components/ui/confirm";
import type { AiAnalysis, Incident, Severity, TimelineEntry } from "@/types/api";

const SEVERITY_ORDER: Severity[] = ["LOW", "MEDIUM", "HIGH", "CRITICAL"];

/** Rich-text tag for actor names inside translated sentences (keeps e-mails/usernames from reordering). */
const nameTag = (chunks: React.ReactNode) => <bdi>{chunks}</bdi>;

export default function IncidentDetailPage() {
  const t = useTranslations("incidents.detail");
  const params = useParams<{ reference: string }>();
  const reference = decodeURIComponent(params.reference);

  const [tab, setTab] = useState<"response" | "postmortem">("response");
  const details = useQuery({
    queryKey: ["incidents", "detail", reference],
    queryFn: () => incidentsApi.get(reference),
    refetchInterval: 15_000,
  });

  if (details.isLoading) return <DetailSkeleton />;
  if (details.error || !details.data) {
    return (
      <div className="space-y-4">
        <BackLink />
        <ErrorNote message={details.error ? errorMessage(details.error) : t("notFound")} />
      </div>
    );
  }

  const { incident, timeline } = details.data;
  const resolved = incident.status === "RESOLVED";
  const showPostmortem = resolved && tab === "postmortem";
  return (
    <div className="space-y-6">
      <BackLink />
      <IncidentHeader incident={incident} />
      {resolved && (
        <div role="group" aria-label={t("tabs.label")}>
          <Segmented
            value={tab}
            onChange={setTab}
            options={[{ value: "response", label: t("tabs.response") }, { value: "postmortem", label: t("tabs.postmortem") }]}
          />
        </div>
      )}
      {showPostmortem ? (
        <PostmortemSection reference={incident.reference} />
      ) : (
        <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_380px]">
          <div className="space-y-6">
            <AnalysisPanel incident={incident} />
            <TimelineCard reference={incident.reference} timeline={timeline} resolved={resolved} />
          </div>
          <ActionsPanel incident={incident} />
        </div>
      )}
    </div>
  );
}

function BackLink() {
  const t = useTranslations("incidents.detail");
  return (
    <Link href="/incidents" className="inline-flex items-center gap-1.5 text-xs text-muted hover:text-jade-400">
      <ArrowLeft className="h-3.5 w-3.5 rtl:rotate-180" aria-hidden /> {t("back")}
    </Link>
  );
}

function DetailSkeleton() {
  return (
    <div className="space-y-6" aria-busy="true">
      <Skeleton className="h-4 w-24" />
      <Skeleton className="h-36 w-full rounded-2xl" />
      <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_380px]">
        <Skeleton className="h-80 w-full rounded-2xl" />
        <Skeleton className="h-64 w-full rounded-2xl" />
      </div>
    </div>
  );
}

/** Invalidate everything incident-related after a mutation. */
function useInvalidateIncidents() {
  const queryClient = useQueryClient();
  return () => Promise.all([
    queryClient.invalidateQueries({ queryKey: ["incidents"] }),
    queryClient.invalidateQueries({ queryKey: ["alerts"] }),
  ]);
}

// ---------------------------------------------------------------- header

function IncidentHeader({ incident }: { incident: Incident }) {
  const t = useTranslations("incidents");
  const minutes = (value?: number) => (value != null ? t("units.minutes", { value: formatNumber(value) }) : "—");
  const stats = [
    { key: "payments", label: t("detail.stats.affectedPayments"), value: formatNumber(incident.affectedPayments), icon: <Flame className="h-4 w-4" aria-hidden /> },
    { key: "amount", label: t("detail.stats.amountAtRisk"), value: formatReporting(incident.affectedAmount), icon: <TrendingUp className="h-4 w-4" aria-hidden /> },
    { key: "tta", label: t("detail.stats.timeToAcknowledge"), value: minutes(incident.minutesToAcknowledge), icon: <Timer className="h-4 w-4" aria-hidden /> },
    { key: "ttr", label: t("detail.stats.timeToResolve"), value: minutes(incident.minutesToResolve), icon: <CircleCheck className="h-4 w-4" aria-hidden /> },
  ];

  return (
    <Card className={cn("relative overflow-hidden", incident.severity === "CRITICAL" && incident.status !== "RESOLVED" && "border-danger/40")}>
      <CardBody>
        <div className="flex flex-wrap items-center gap-2">
          <SeverityBadge severity={incident.severity} />
          <GenericStatusBadge status={incident.status} />
          {incident.providerCode && (
            <Badge tone="ink"><Server className="h-3 w-3" role="img" aria-label={t("list.provider")} /><span dir="ltr">{incident.providerCode}</span></Badge>
          )}
          <SlaChip incident={incident} kind="ack" />
          <SlaChip incident={incident} kind="resolve" />
          <EscalationBadge level={incident.escalationLevel} />
          <span className="font-mono text-xs text-muted" dir="ltr">{incident.reference}</span>
        </div>
        <h1 className="mt-3 font-display text-2xl font-semibold tracking-tight" dir="auto">{incident.title}</h1>
        {incident.description && <p className="mt-2 max-w-3xl text-sm text-muted" dir="auto">{incident.description}</p>}
        <p className="mt-2 text-xs text-muted">
          {t("detail.opened", { time: timeAgo(incident.openedAt), date: formatDateTime(incident.openedAt) })}
          {incident.acknowledgedBy && t.rich("detail.acknowledgedBy", { actor: incident.acknowledgedBy, name: nameTag })}
          {incident.resolvedBy && t.rich("detail.resolvedBy", { actor: incident.resolvedBy, time: timeAgo(incident.resolvedAt), name: nameTag })}
        </p>
        {incident.resolutionNote && (
          <div className="mt-3 rounded-lg border border-jade-500/30 bg-jade-500/5 px-3 py-2 text-sm">
            <span className="text-xs uppercase tracking-wider text-jade-400">{t("detail.resolution")}</span>
            <p className="mt-0.5" dir="auto">{incident.resolutionNote}</p>
          </div>
        )}

        <div className="mt-5 grid grid-cols-2 gap-3 lg:grid-cols-4">
          {stats.map((s) => (
            <div key={s.key} className="rounded-xl border border-border bg-surface-2/50 p-3">
              <div className="flex items-center gap-1.5 text-[11px] uppercase tracking-wider text-muted">
                <span className="text-jade-400">{s.icon}</span>{s.label}
              </div>
              <p className="mt-1 font-display text-lg font-semibold ltr-nums">{s.value}</p>
            </div>
          ))}
        </div>
      </CardBody>
    </Card>
  );
}

// ---------------------------------------------------------------- AI analysis

const ANALYSIS_STEPS = ["collect", "correlate", "patterns", "routing", "hypothesis"] as const;

function AnalysisPanel({ incident }: { incident: Incident }) {
  const t = useTranslations("incidents.analysis");
  const canUseAi = usePermission("AI_USE");
  const invalidate = useInvalidateIncidents();
  const investigate = useMutation({
    mutationFn: () => aiApi.investigate(incident.reference),
    onSuccess: async () => {
      notify.success(t("toastDone"));
      await invalidate();
    },
    onError: (e) => notify.error(e, t("toastFailed")),
  });
  const analysis = incident.aiAnalysis;

  return (
    <Card className="relative overflow-hidden">
      <div className="pointer-events-none absolute -end-24 -top-24 h-56 w-56 rounded-full bg-jade-500/10 blur-3xl" aria-hidden />
      <CardHeader
        icon={<Brain className="h-4 w-4" aria-hidden />}
        title={t("title")}
        subtitle={analysis ? t("subtitleGenerated", { engine: analysis.engine, time: timeAgo(analysis.generatedAt) }) : t("subtitleEmpty")}
        actions={canUseAi && (
          <Button
            size="sm"
            variant={analysis ? "outline" : "primary"}
            loading={investigate.isPending}
            onClick={() => investigate.mutate()}
          >
            {!investigate.isPending && (analysis ? <RefreshCw className="h-4 w-4" aria-hidden /> : <Sparkles className="h-4 w-4" aria-hidden />)}
            {analysis ? t("rerun") : t("investigate")}
          </Button>
        )}
      />
      <CardBody>
        <ErrorNote message={investigate.error ? errorMessage(investigate.error) : null} />
        {investigate.isPending ? (
          <AnalysingSteps />
        ) : analysis ? (
          <AnalysisView analysis={analysis} />
        ) : (
          <Empty
            icon={<Bot className="h-8 w-8" aria-hidden />}
            title={t("emptyTitle")}
            hint={canUseAi ? t("emptyHint") : t("emptyHintNoAccess")}
          />
        )}
      </CardBody>
    </Card>
  );
}

function AnalysingSteps() {
  const t = useTranslations("incidents.analysis");
  const [step, setStep] = useState(0);
  useEffect(() => {
    const id = setInterval(() => setStep((s) => Math.min(s + 1, ANALYSIS_STEPS.length - 1)), 1400);
    return () => clearInterval(id);
  }, []);

  return (
    <div className="space-y-3 py-2" aria-live="polite">
      <p className="flex items-center gap-2 text-sm text-jade-400">
        <Sparkles className="h-4 w-4 animate-pulse motion-reduce:animate-none" aria-hidden /> {t("analysing")}
      </p>
      <ol className="space-y-2">
        {ANALYSIS_STEPS.map((key, i) => (
          <li
            key={key}
            className={cn("flex items-center gap-2.5 text-sm transition-opacity", i > step ? "opacity-35" : "opacity-100")}
          >
            {i < step ? (
              <Check className="h-4 w-4 text-jade-400" aria-hidden />
            ) : i === step ? (
              <Loader2 className="h-4 w-4 animate-spin text-jade-400" aria-hidden />
            ) : (
              <CircleDot className="h-4 w-4 text-muted" aria-hidden />
            )}
            {t(`steps.${key}`)}
          </li>
        ))}
      </ol>
      <div className="h-1 overflow-hidden rounded-full bg-surface-2" aria-hidden>
        <div
          className="h-full rounded-full bg-jade-500 transition-all duration-700"
          style={{ width: `${((step + 1) / ANALYSIS_STEPS.length) * 90}%` }}
        />
      </div>
    </div>
  );
}

function AnalysisView({ analysis }: { analysis: AiAnalysis }) {
  const t = useTranslations("incidents.analysis");
  // Backend reports confidence as 0..1; tolerate a 0..100 scale too.
  const confidence = Math.round(analysis.confidence <= 1 ? analysis.confidence * 100 : analysis.confidence);
  const tone = confidence >= 75 ? "bg-jade-500" : confidence >= 50 ? "bg-warning" : "bg-danger";

  return (
    <div className="space-y-5">
      <div>
        <h4 className="text-xs uppercase tracking-wider text-muted">{t("summary")}</h4>
        <p className="mt-1 text-sm leading-relaxed" dir="auto">{analysis.summary}</p>
      </div>
      <div className="rounded-xl border border-jade-500/30 bg-jade-500/5 p-4">
        <h4 className="flex items-center gap-1.5 text-xs uppercase tracking-wider text-jade-400">
          <ShieldAlert className="h-3.5 w-3.5" aria-hidden /> {t("rootCause")}
        </h4>
        <p className="mt-1 text-sm leading-relaxed" dir="auto">{analysis.rootCause}</p>
      </div>
      {analysis.recommendations.length > 0 && (
        <div>
          <h4 className="text-xs uppercase tracking-wider text-muted">{t("recommendations")}</h4>
          <ol className="mt-2 space-y-2">
            {analysis.recommendations.map((r, i) => (
              <li key={i} className="flex gap-3 text-sm">
                <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-jade-500/15 font-mono text-[11px] text-jade-400" aria-hidden>
                  {i + 1}
                </span>
                <span className="leading-relaxed" dir="auto">{r}</span>
              </li>
            ))}
          </ol>
        </div>
      )}
      <div className="flex flex-wrap items-center gap-4 border-t border-border pt-4">
        <div className="min-w-48 flex-1">
          <div className="flex items-center justify-between text-xs">
            <span className="uppercase tracking-wider text-muted">{t("confidence")}</span>
            <span className="font-mono">{confidence}%</span>
          </div>
          <div
            className="mt-1.5 h-2 overflow-hidden rounded-full bg-surface-2"
            role="meter"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={confidence}
            aria-label={t("confidenceLabel")}
          >
            <div className={cn("h-full rounded-full transition-all", tone)} style={{ width: `${confidence}%` }} />
          </div>
        </div>
        <div className="text-xs text-muted">
          <Badge tone="brass"><Bot className="h-3 w-3" aria-hidden /><span dir="ltr">{analysis.engine}</span></Badge>
          <span className="ms-2">{formatDateTime(analysis.generatedAt)}</span>
        </div>
      </div>
      <p className="text-[11px] text-muted">{t("aiContentNote")}</p>
    </div>
  );
}

// ---------------------------------------------------------------- timeline

const kindIcon: Record<string, { icon: React.ReactNode; className: string }> = {
  OPENED: { icon: <Flame className="h-3.5 w-3.5" />, className: "bg-danger/15 text-danger" },
  ALERT_CORRELATED: { icon: <Link2 className="h-3.5 w-3.5" />, className: "bg-info/15 text-info" },
  ACKNOWLEDGED: { icon: <Check className="h-3.5 w-3.5" />, className: "bg-warning/15 text-warning" },
  INVESTIGATING: { icon: <Search className="h-3.5 w-3.5" />, className: "bg-info/15 text-info" },
  ESCALATED: { icon: <TrendingUp className="h-3.5 w-3.5" />, className: "bg-danger/15 text-danger" },
  RESOLVED: { icon: <CircleCheck className="h-3.5 w-3.5" />, className: "bg-jade-500/15 text-jade-400" },
  NOTE: { icon: <MessageSquare className="h-3.5 w-3.5" />, className: "bg-ink-400/15 text-muted" },
  AI_ANALYSIS: { icon: <Sparkles className="h-3.5 w-3.5" />, className: "bg-jade-500/15 text-jade-400" },
  SLA_BREACHED: { icon: <TimerOff className="h-3.5 w-3.5" />, className: "bg-danger/15 text-danger" },
  ESCALATION_NOTIFIED: { icon: <BellRing className="h-3.5 w-3.5" />, className: "bg-warning/15 text-warning" },
  POSTMORTEM_PUBLISHED: { icon: <FileText className="h-3.5 w-3.5" />, className: "bg-jade-500/15 text-jade-400" },
};
const fallbackKind = { icon: <CircleDot className="h-3.5 w-3.5" />, className: "bg-surface-2 text-muted" };

function TimelineCard({ reference, timeline, resolved }: { reference: string; timeline: TimelineEntry[]; resolved: boolean }) {
  const t = useTranslations("incidents.timeline");
  const canManage = usePermission("INCIDENT_MANAGE");
  const invalidate = useInvalidateIncidents();
  const [note, setNote] = useState("");
  const addNote = useMutation({
    mutationFn: (text: string) => incidentsApi.addNote(reference, text),
    onSuccess: async () => {
      setNote("");
      notify.success(t("toastNoteAdded"));
      await invalidate();
    },
    onError: (e) => notify.error(e, t("toastNoteFailed")),
  });

  const kindLabel = (kind: string) => (t.has(`kinds.${kind}`) ? t(`kinds.${kind}`) : humanize(kind));
  const entries = useMemo(
    () => [...timeline].sort((a, b) => new Date(a.occurredAt).getTime() - new Date(b.occurredAt).getTime()),
    [timeline],
  );

  return (
    <Card>
      <CardHeader
        icon={<Timer className="h-4 w-4" aria-hidden />}
        title={t("title")}
        subtitle={t("events", { count: entries.length, formatted: formatNumber(entries.length) })}
      />
      <CardBody>
        {entries.length === 0 ? (
          <Empty title={t("empty")} />
        ) : (
          <ol className="relative space-y-5 before:absolute before:bottom-2 before:start-[13px] before:top-2 before:w-px before:bg-border">
            {entries.map((e, i) => {
              const k = kindIcon[e.kind] ?? fallbackKind;
              return (
                <li key={`${e.occurredAt}-${i}`} className="relative flex gap-3">
                  <span className={cn("relative z-10 flex h-7 w-7 shrink-0 items-center justify-center rounded-full ring-4 ring-[var(--bg)]", k.className)} aria-hidden>
                    {k.icon}
                  </span>
                  <div className="min-w-0 flex-1 pt-0.5">
                    <div className="flex flex-wrap items-baseline justify-between gap-x-3">
                      <span className="text-xs font-medium uppercase tracking-wider text-muted">{kindLabel(e.kind)}</span>
                      <time className="text-[11px] text-muted" dateTime={e.occurredAt} title={formatDateTime(e.occurredAt)}>
                        {timeAgo(e.occurredAt)}
                      </time>
                    </div>
                    <p className="mt-0.5 whitespace-pre-wrap break-words text-sm" dir="auto">{e.message}</p>
                    {e.actor && <p className="mt-0.5 text-[11px] text-muted">{t.rich("by", { actor: e.actor, name: nameTag })}</p>}
                  </div>
                </li>
              );
            })}
          </ol>
        )}

        {canManage && (
          <form
            className="mt-6 space-y-2 border-t border-border pt-4"
            onSubmit={(e) => {
              e.preventDefault();
              if (note.trim()) addNote.mutate(note.trim());
            }}
          >
            <Label htmlFor="incident-note">{resolved ? t("addNotePostIncident") : t("addNote")}</Label>
            <Textarea
              id="incident-note"
              dir="auto"
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder={t("notePlaceholder")}
            />
            <ErrorNote message={addNote.error ? errorMessage(addNote.error) : null} />
            <div className="flex justify-end">
              <Button type="submit" size="sm" variant="secondary" loading={addNote.isPending} disabled={!note.trim()}>
                <MessageSquare className="h-4 w-4" aria-hidden /> {t("addNote")}
              </Button>
            </div>
          </form>
        )}
      </CardBody>
    </Card>
  );
}

// ---------------------------------------------------------------- actions

function ActionsPanel({ incident }: { incident: Incident }) {
  const t = useTranslations("incidents.actions");
  const label = useEnumLabel();
  const canManage = usePermission("INCIDENT_MANAGE");
  const invalidate = useInvalidateIncidents();
  const higher = SEVERITY_ORDER.slice(SEVERITY_ORDER.indexOf(incident.severity) + 1);
  const [escalateTo, setEscalateTo] = useState<Severity | "">("");
  const [resolveOpen, setResolveOpen] = useState(false);

  const transition = useMutation({
    mutationFn: (action: "acknowledge" | "investigate") => incidentsApi.transition(incident.reference, action),
    onSuccess: async (_data, action) => {
      notify.success(t(action === "acknowledge" ? "toastAcknowledged" : "toastInvestigating", { reference: incident.reference }));
      await invalidate();
    },
    onError: (e) => notify.error(e, t("toastTransitionFailed")),
  });
  const escalate = useMutation({
    mutationFn: (severity: Severity) => incidentsApi.escalate(incident.reference, severity),
    onSuccess: async (_data, severity) => {
      setEscalateTo("");
      notify.success(t("toastEscalated", { reference: incident.reference, severity: label("severity", severity) }));
      await invalidate();
    },
    onError: (e) => notify.error(e, t("toastEscalateFailed")),
  });

  async function confirmEscalate(severity: Severity) {
    const ok = await confirmAction({
      title: t("confirmEscalateTitle", { reference: incident.reference, severity: label("severity", severity) }),
      description: t("confirmEscalateDescription"),
      confirmLabel: t("escalate"),
      tone: "danger",
    });
    if (ok) escalate.mutate(severity);
  }

  const resolved = incident.status === "RESOLVED";
  const error = transition.error ?? escalate.error;

  return (
    <div className="space-y-6">
      <Card>
        <CardHeader
          icon={<ShieldAlert className="h-4 w-4" aria-hidden />}
          title={t("title")}
          subtitle={t("status", { status: label("status", incident.status) })}
        />
        <CardBody className="space-y-4">
          {!canManage ? (
            <p className="text-sm text-muted">{t("readOnly")}</p>
          ) : resolved ? (
            <Empty icon={<CircleCheck className="h-7 w-7 text-jade-400" aria-hidden />} title={t("resolvedTitle")} hint={t("resolvedHint")} className="py-4" />
          ) : (
            <>
              <div className="grid gap-2">
                {incident.status === "OPEN" && (
                  <Button
                    variant="secondary"
                    className="justify-start"
                    loading={transition.isPending && transition.variables === "acknowledge"}
                    disabled={transition.isPending}
                    onClick={() => transition.mutate("acknowledge")}
                  >
                    <Check className="h-4 w-4" aria-hidden /> {t("acknowledge")}
                  </Button>
                )}
                {(incident.status === "OPEN" || incident.status === "ACKNOWLEDGED") && (
                  <Button
                    variant="secondary"
                    className="justify-start"
                    loading={transition.isPending && transition.variables === "investigate"}
                    disabled={transition.isPending}
                    onClick={() => transition.mutate("investigate")}
                  >
                    <Search className="h-4 w-4" aria-hidden /> {t("investigate")}
                  </Button>
                )}
                <Button className="justify-start" onClick={() => setResolveOpen(true)}>
                  <CircleCheck className="h-4 w-4" aria-hidden /> {t("resolve")}
                </Button>
              </div>

              <div className="border-t border-border pt-4">
                <Label htmlFor="escalate">{t("escalateLabel")}</Label>
                {higher.length === 0 ? (
                  <p className="text-xs text-muted">{t("highestSeverity")}</p>
                ) : (
                  <div className="flex gap-2">
                    <Select
                      id="escalate"
                      className="flex-1"
                      value={escalateTo}
                      onChange={(e) => setEscalateTo(e.target.value as Severity | "")}
                    >
                      <option value="">{t("selectSeverity")}</option>
                      {higher.map((s) => <option key={s} value={s}>{label("severity", s)}</option>)}
                    </Select>
                    <Button
                      variant="danger"
                      disabled={!escalateTo}
                      loading={escalate.isPending}
                      onClick={() => escalateTo && void confirmEscalate(escalateTo)}
                    >
                      <TrendingUp className="h-4 w-4" aria-hidden /> {t("escalate")}
                    </Button>
                  </div>
                )}
              </div>
              <ErrorNote message={error ? errorMessage(error) : null} />
            </>
          )}
        </CardBody>
      </Card>

      <ResolveDialog incident={incident} open={resolveOpen} onOpenChange={setResolveOpen} onResolved={invalidate} />
    </div>
  );
}

function ResolveDialog({ incident, open, onOpenChange, onResolved }: {
  incident: Incident; open: boolean; onOpenChange: (open: boolean) => void; onResolved: () => Promise<unknown>;
}) {
  const t = useTranslations("incidents.resolve");
  const tc = useTranslations("common.actions");
  const [note, setNote] = useState("");
  const resolve = useMutation({
    mutationFn: (text: string) => incidentsApi.resolve(incident.reference, text),
    onSuccess: async () => {
      notify.success(t("toastResolved", { reference: incident.reference }));
      await onResolved();
      setOpen(false);
    },
    onError: (e) => notify.error(e, t("toastFailed")),
  });

  async function submit() {
    const text = note.trim();
    if (!text) return;
    const ok = await confirmAction({
      title: t("confirmTitle", { reference: incident.reference }),
      description: t("confirmDescription"),
      confirmLabel: t("submit"),
    });
    if (ok) resolve.mutate(text);
  }

  function setOpen(next: boolean) {
    if (!next) {
      setNote("");
      resolve.reset();
    }
    onOpenChange(next);
  }

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogContent title={t("title")} description={`${incident.reference} · ${incident.title}`}>
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            void submit();
          }}
        >
          <div>
            <Label htmlFor="incident-resolution">{t("note")}</Label>
            <Textarea
              id="incident-resolution"
              required
              aria-required="true"
              autoFocus
              dir="auto"
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder={t("placeholder")}
            />
          </div>
          <ErrorNote message={resolve.error ? errorMessage(resolve.error) : null} />
          <div className="flex justify-end gap-2">
            <Button type="button" variant="ghost" onClick={() => setOpen(false)}>{tc("cancel")}</Button>
            <Button type="submit" loading={resolve.isPending} disabled={!note.trim()}>{t("submit")}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
