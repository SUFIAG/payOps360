"use client";

import { useState } from "react";
import Link from "next/link";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Gavel } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { disputesApi } from "@/lib/api/refunds";
import { usePermission } from "@/lib/auth/session";
import { formatDateTime, formatMoney } from "@/lib/utils";
import { Card, Empty, ErrorNote, PageHeader, Segmented, Skeleton } from "@/components/ui/primitives";
import {
  CasePagination, DISPUTE_STATUSES, DisputeStatusBadge, DueBy, OpenDisputeDialog, PaymentLink,
} from "@/components/refunds/refund-ui";
import type { Dispute, DisputeStatus } from "@/types/api";

const PAGE_SIZE = 25;
type Tab = DisputeStatus | "ALL";

export default function DisputesPage() {
  const t = useTranslations("disputes");
  const canManage = usePermission("DISPUTE_MANAGE");
  const [tab, setTab] = useState<Tab>("OPEN");
  const [page, setPage] = useState(0);
  const disputes = useQuery({
    queryKey: ["disputes", "list", tab, page],
    queryFn: () => disputesApi.list({ status: tab === "ALL" ? undefined : tab, page, size: PAGE_SIZE }),
    placeholderData: keepPreviousData,
  });

  const tabs: { value: Tab; label: string }[] = [
    ...DISPUTE_STATUSES.map((s) => ({ value: s as Tab, label: t(`status.${s}`) })),
    { value: "ALL", label: t("tabs.all") },
  ];

  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} actions={canManage ? <OpenDisputeDialog /> : undefined} />
      <div className="overflow-x-auto" role="group" aria-label={t("tabs.label")}>
        <Segmented value={tab} options={tabs} onChange={(v) => { setTab(v); setPage(0); }} />
      </div>
      <ErrorNote message={disputes.isError ? errorMessage(disputes.error) : null} />
      <Card className="overflow-hidden">
        <DisputesTable rows={disputes.data?.items} loading={disputes.isPending} />
        {disputes.data && (
          <CasePagination
            page={disputes.data.page}
            totalPages={disputes.data.totalPages}
            totalItems={disputes.data.totalItems}
            size={disputes.data.size}
            fetching={disputes.isFetching}
            onPage={setPage}
          />
        )}
      </Card>
    </div>
  );
}

function DisputesTable({ rows, loading }: { rows?: Dispute[]; loading: boolean }) {
  const t = useTranslations("disputes");
  if (loading) {
    return (
      <div className="space-y-2 p-5">
        {Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}
      </div>
    );
  }
  if (!rows?.length) {
    return <Empty icon={<Gavel className="h-6 w-6" aria-hidden />} title={t("empty.title")} hint={t("empty.hint")} />;
  }
  const th = "px-4 py-3 font-medium text-start";
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[880px] text-sm">
        <caption className="sr-only">{t("table.caption")}</caption>
        <thead>
          <tr className="border-b border-border text-xs uppercase tracking-wider text-muted">
            <th scope="col" className={th}>{t("table.dispute")}</th>
            <th scope="col" className={th}>{t("table.payment")}</th>
            <th scope="col" className={th}>{t("table.reasonCode")}</th>
            <th scope="col" className="px-4 py-3 text-end font-medium">{t("table.amount")}</th>
            <th scope="col" className={th}>{t("table.status")}</th>
            <th scope="col" className={th}>{t("table.dueBy")}</th>
            <th scope="col" className={th}>{t("table.opened")}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((d) => (
            <tr key={d.id} className="border-b border-border/60 transition-colors hover:bg-surface-2/60">
              <td className="px-4 py-2.5">
                <Link href={`/disputes/${d.id}`} className="font-medium text-jade-400 hover:underline">
                  {t("table.disputeId", { id: d.id })}
                </Link>
              </td>
              <td className="px-4 py-2.5"><PaymentLink reference={d.paymentReference} /></td>
              <td className="px-4 py-2.5 font-mono text-xs" dir="ltr">{d.reasonCode}</td>
              <td className="px-4 py-2.5 text-end font-medium tabular-nums"><span className="ltr-nums">{formatMoney(d.amount, d.currency)}</span></td>
              <td className="px-4 py-2.5"><DisputeStatusBadge status={d.status} /></td>
              <td className="px-4 py-2.5"><DueBy dispute={d} /></td>
              <td className="px-4 py-2.5 whitespace-nowrap text-muted">{formatDateTime(d.createdAt)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
