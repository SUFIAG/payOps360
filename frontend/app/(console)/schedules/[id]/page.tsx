"use client";

import { use, useState } from "react";
import Link from "next/link";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ArrowLeft } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { schedulesApi } from "@/lib/api/schedules";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatMoney } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, ErrorNote, PageHeader, Skeleton } from "@/components/ui/primitives";
import { confirmAction } from "@/components/ui/confirm";
import { CasePagination } from "@/components/refunds/refund-ui";
import { RunStatusBadge, ScheduleStatusBadge, ruleDate, useRuleSummary, useScheduleError } from "@/components/schedules/schedule-ui";
import { DataTable, DetailList } from "@/components/phase5/ui";
import type { ScheduleRun } from "@/types/api";

type Action = "pause" | "resume" | "cancel" | "runNow";

export default function ScheduleDetailPage({ params }: { params: Promise<{ id: string }> }) {
  const { id: raw } = use(params);
  const id = Number(raw);
  const t = useTranslations("schedules");
  const qc = useQueryClient();
  const summary = useRuleSummary();
  const scheduleError = useScheduleError();
  const canManage = usePermission("SCHEDULE_MANAGE");
  const [page, setPage] = useState(0);
  const valid = Number.isInteger(id) && id > 0;
  const schedule = useQuery({ queryKey: ["schedules", "detail", id], queryFn: () => schedulesApi.get(id), enabled: valid });
  const runs = useQuery({ queryKey: ["schedules", "runs", id, page], queryFn: () => schedulesApi.runs(id, page), enabled: valid, placeholderData: keepPreviousData });
  const act = useMutation({
    mutationFn: async (a: Action) => {
      if (a === "pause") return schedulesApi.pause(id);
      if (a === "resume") return schedulesApi.resume(id);
      if (a === "cancel") return schedulesApi.cancel(id);
      return schedulesApi.runNow(id);
    },
    onSuccess: (res, a) => {
      if (a === "runNow") {
        const run = res as ScheduleRun;
        if (run.status === "FAILED") notify.error(new Error(t("actions.ranFailed", { error: run.error ?? "" })));
        else notify.success(t("actions.ranOk", { reference: run.paymentReference ?? "" }));
      } else notify.success(t(`actions.${a === "pause" ? "paused" : a === "resume" ? "resumed" : "cancelled"}`));
      qc.invalidateQueries({ queryKey: ["schedules"] });
    },
    onError: (e) => notify.error(new Error(scheduleError(e))),
  });

  if (!valid) return <ErrorNote message={t("detail.invalidId")} />;
  const s = schedule.data;
  const ask = async (a: Action) => {
    if (!s) return;
    const ok = await confirmAction({
      title: t(`actions.${a}Title`, { name: s.name }),
      description: t(`actions.${a}Description`, { amount: formatMoney(s.amount, s.currency) }),
      tone: a === "cancel" ? "danger" : "default",
    });
    if (ok) act.mutate(a);
  };
  return (
    <div className="space-y-5">
      <Link href="/schedules" className="inline-flex items-center gap-1 text-sm text-muted hover:text-foreground"><ArrowLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /> {t("detail.back")}</Link>
      <ErrorNote message={schedule.isError ? errorMessage(schedule.error) : null} />
      {!s ? <Skeleton className="h-48 w-full" /> : (
        <>
          <PageHeader title={s.name} subtitle={t("detail.heading", { id: s.id })} actions={canManage && (
            <div className="flex flex-wrap gap-2">
              {s.status === "ACTIVE" && <Button onClick={() => ask("runNow")}>{t("actions.runNow")}</Button>}
              {s.status === "ACTIVE" && <Button variant="secondary" onClick={() => ask("pause")}>{t("actions.pause")}</Button>}
              {s.status === "PAUSED" && <Button onClick={() => ask("resume")}>{t("actions.resume")}</Button>}
              {(s.status === "ACTIVE" || s.status === "PAUSED") && <Button variant="danger" onClick={() => ask("cancel")}>{t("actions.cancel")}</Button>}
            </div>
          )} />
          {s.status === "PAUSED" && s.pauseReason && <ErrorNote message={t("detail.pausedBecause", { reason: s.pauseReason })} />}
          <div className="grid gap-5 lg:grid-cols-3">
            <Card className="lg:col-span-2"><CardBody>
              <DetailList items={[
                [t("table.status"), <ScheduleStatusBadge key="s" status={s.status} />],
                [t("table.amount"), <span key="a" className="ltr-nums">{formatMoney(s.amount, s.currency)}</span>],
                [t("detail.repeats"), summary(s.rule, s.maxOccurrences)],
                [t("detail.provider"), s.providerCode],
                [t("detail.method"), s.method],
                [t("detail.customer"), s.customerRef],
                [t("detail.timeZone"), s.rule.timeZone],
                [t("detail.nextRun"), s.nextRunAt ? formatDateTime(s.nextRunAt) : "—"],
                [t("detail.lastRun"), s.lastRunAt ? formatDateTime(s.lastRunAt) : "—"],
                [t("detail.runs"), s.maxOccurrences ? t("detail.runsOfMax", { count: s.occurrencesRun, max: s.maxOccurrences }) : String(s.occurrencesRun)],
                [t("detail.failures"), String(s.consecutiveFailures)],
                [t("detail.startDate"), ruleDate(s.rule.startDate)],
                [t("detail.endDate"), s.rule.endDate ? ruleDate(s.rule.endDate) : t("detail.noEnd")],
                [t("detail.createdBy"), s.createdByEmail],
                [t("detail.description"), s.description],
              ]} />
            </CardBody></Card>
            <Card><CardHeader title={t("detail.upcoming")} /><CardBody>
              {s.upcoming.length ? <ol className="list-decimal space-y-1 ps-5 text-sm">{s.upcoming.map((u) => <li key={u}>{formatDateTime(u)}</li>)}</ol> : <p className="text-sm text-muted">{t("detail.noUpcoming")}</p>}
            </CardBody></Card>
          </div>
          <Card className="overflow-hidden">
            <CardHeader title={t("detail.history")} />
            <DataTable<ScheduleRun> caption={t("runs.caption")} loading={runs.isPending} rows={runs.data?.items} rowKey={(r) => r.id} emptyTitle={t("detail.historyEmpty")} columns={[
              { key: "o", header: t("runs.occurrence"), cell: (r) => formatDateTime(r.occurrenceAt) },
              { key: "s", header: t("runs.status"), cell: (r) => <RunStatusBadge status={r.status} /> },
              { key: "t", header: t("runs.trigger"), cell: (r) => t(`trigger.${r.trigger}`) },
              { key: "p", header: t("runs.payment"), cell: (r) => (r.paymentReference ? <Link className="font-mono text-xs text-jade-400 hover:underline" dir="ltr" href={`/payments/${r.paymentReference}`}>{r.paymentReference}</Link> : "—") },
              { key: "e", header: t("runs.error"), cell: (r) => <span className="text-xs text-muted">{r.error ?? ""}</span> },
              { key: "f", header: t("runs.finished"), cell: (r) => (r.finishedAt ? formatDateTime(r.finishedAt) : "—") },
            ]} />
            {runs.data && <CasePagination page={runs.data.page} totalPages={runs.data.totalPages} totalItems={runs.data.totalItems} size={runs.data.size} fetching={runs.isFetching} onPage={setPage} />}
          </Card>
        </>
      )}
    </div>
  );
}
