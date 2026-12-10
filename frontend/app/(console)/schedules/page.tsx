"use client";

import { useState } from "react";
import Link from "next/link";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { CalendarClock, Plus } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { schedulesApi } from "@/lib/api/schedules";
import { usePermission } from "@/lib/auth/session";
import { formatDateTime, formatMoney, formatNumber } from "@/lib/utils";
import { Button, Card, Empty, ErrorNote, PageHeader, Segmented, Skeleton } from "@/components/ui/primitives";
import { CasePagination } from "@/components/refunds/refund-ui";
import { SCHEDULE_STATUSES, ScheduleStatusBadge, useRuleSummary } from "@/components/schedules/schedule-ui";
import type { PaymentSchedule, ScheduleStatus } from "@/types/api";

const PAGE_SIZE = 25;
type Tab = ScheduleStatus | "ALL";

export default function SchedulesPage() {
  const t = useTranslations("schedules");
  const canManage = usePermission("SCHEDULE_MANAGE");
  const [tab, setTab] = useState<Tab>("ACTIVE");
  const [page, setPage] = useState(0);
  const schedules = useQuery({
    queryKey: ["schedules", "list", tab, page],
    queryFn: () => schedulesApi.list({ status: tab === "ALL" ? undefined : tab, page, size: PAGE_SIZE }),
    placeholderData: keepPreviousData,
  });

  const tabs: { value: Tab; label: string }[] = [
    ...SCHEDULE_STATUSES.map((s) => ({ value: s as Tab, label: t(`status.${s}`) })),
    { value: "ALL", label: t("tabs.all") },
  ];

  return (
    <div className="space-y-5">
      <PageHeader
        title={t("title")}
        subtitle={t("subtitle")}
        actions={canManage && (
          <Button asChild>
            <Link href="/schedules/new"><Plus className="h-4 w-4" aria-hidden /> {t("new")}</Link>
          </Button>
        )}
      />
      <div className="overflow-x-auto" role="group" aria-label={t("tabs.label")}>
        <Segmented value={tab} options={tabs} onChange={(v) => { setTab(v); setPage(0); }} />
      </div>
      <ErrorNote message={schedules.isError ? errorMessage(schedules.error) : null} />
      <Card className="overflow-hidden">
        <SchedulesTable rows={schedules.data?.items} loading={schedules.isPending} />
        {schedules.data && (
          <CasePagination
            page={schedules.data.page}
            totalPages={schedules.data.totalPages}
            totalItems={schedules.data.totalItems}
            size={schedules.data.size}
            fetching={schedules.isFetching}
            onPage={setPage}
          />
        )}
      </Card>
    </div>
  );
}

function SchedulesTable({ rows, loading }: { rows?: PaymentSchedule[]; loading: boolean }) {
  const t = useTranslations("schedules");
  const summary = useRuleSummary();
  if (loading) {
    return (
      <div className="space-y-2 p-5">
        {Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}
      </div>
    );
  }
  if (!rows?.length) {
    return <Empty icon={<CalendarClock className="h-6 w-6" aria-hidden />} title={t("empty.title")} hint={t("empty.hint")} />;
  }
  const th = "px-4 py-3 font-medium text-start";
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[960px] text-sm">
        <caption className="sr-only">{t("table.caption")}</caption>
        <thead>
          <tr className="border-b border-border text-xs uppercase tracking-wider text-muted">
            <th scope="col" className={th}>{t("table.name")}</th>
            <th scope="col" className="px-4 py-3 text-end font-medium">{t("table.amount")}</th>
            <th scope="col" className={th}>{t("table.frequency")}</th>
            <th scope="col" className={th}>{t("table.nextRun")}</th>
            <th scope="col" className={th}>{t("table.status")}</th>
            <th scope="col" className="px-4 py-3 text-end font-medium">{t("table.runs")}</th>
            <th scope="col" className={th}>{t("table.lastRun")}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((s) => (
            <tr key={s.id} className="border-b border-border/60 transition-colors hover:bg-surface-2/60">
              <td className="px-4 py-2.5">
                <Link href={`/schedules/${s.id}`} className="font-medium text-jade-400 hover:underline">{s.name}</Link>
                <span className="block font-mono text-xs text-muted" dir="ltr">{s.providerCode} · {s.customerRef}</span>
              </td>
              <td className="px-4 py-2.5 text-end font-medium tabular-nums"><span className="ltr-nums">{formatMoney(s.amount, s.currency)}</span></td>
              <td className="max-w-[18rem] px-4 py-2.5 text-muted">{summary(s.rule, s.maxOccurrences)}</td>
              <td className="px-4 py-2.5 whitespace-nowrap">{s.nextRunAt ? formatDateTime(s.nextRunAt) : "—"}</td>
              <td className="px-4 py-2.5"><ScheduleStatusBadge status={s.status} /></td>
              <td className="px-4 py-2.5 text-end tabular-nums">{formatNumber(s.occurrencesRun)}</td>
              <td className="px-4 py-2.5 whitespace-nowrap text-muted">{s.lastRunAt ? formatDateTime(s.lastRunAt) : "—"}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
