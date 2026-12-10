"use client";

import { use } from "react";
import Link from "next/link";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ArrowLeft, Download } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { payoutsApi, type PayoutItem } from "@/lib/api/phase5";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatMoney } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, ErrorNote, PageHeader, Skeleton } from "@/components/ui/primitives";
import { confirmAction } from "@/components/ui/confirm";
import { DataTable, DetailList, EnumBadge } from "@/components/phase5/ui";

export default function PayoutBatchPage({ params }: { params: Promise<{ id: string }> }) {
  const { id: raw } = use(params);
  const id = Number(raw);
  const t = useTranslations("payouts");
  const qc = useQueryClient();
  const canRequest = usePermission("PAYOUT_REQUEST");
  const canApprove = usePermission("PAYOUT_APPROVE");
  const detail = useQuery({ queryKey: ["payouts", "batch", id], queryFn: () => payoutsApi.batch(id), enabled: Number.isFinite(id), refetchInterval: 10_000 });
  const act = useMutation({
    mutationFn: async (action: "submit" | "approve" | "reject" | "cancel") => {
      if (action === "submit") return payoutsApi.submit(id);
      if (action === "approve") return payoutsApi.approve(id);
      if (action === "cancel") return payoutsApi.cancel(id);
      return payoutsApi.reject(id, t("detail.rejectReason"));
    },
    onSuccess: () => { notify.success(t("detail.saved")); qc.invalidateQueries({ queryKey: ["payouts"] }); },
    onError: (e) => notify.error(e),
  });
  const ask = async (action: "submit" | "approve" | "reject" | "cancel") => {
    if (await confirmAction({ title: t(`detail.confirm.${action}`), tone: action === "reject" || action === "cancel" ? "danger" : "default" })) act.mutate(action);
  };

  if (!Number.isFinite(id)) return <ErrorNote message={t("detail.invalid")} />;
  const b = detail.data?.batch;
  return (
    <div className="space-y-5">
      <Link href="/payouts" className="inline-flex items-center gap-1 text-sm text-muted hover:text-foreground"><ArrowLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /> {t("detail.back")}</Link>
      <ErrorNote message={detail.isError ? errorMessage(detail.error) : null} />
      {!b ? <Skeleton className="h-40 w-full" /> : (
        <>
          <PageHeader
            title={`${t("detail.heading")} ${b.reference}`}
            subtitle={b.name ?? undefined}
            actions={
              <div className="flex flex-wrap gap-2">
                {canRequest && b.status === "DRAFT" && <Button onClick={() => ask("submit")}>{t("detail.submit")}</Button>}
                {canApprove && b.status === "PENDING_APPROVAL" && <Button onClick={() => ask("approve")}>{b.awaitingSecondApproval ? t("detail.secondApprove") : t("detail.approve")}</Button>}
                {canApprove && b.status === "PENDING_APPROVAL" && <Button variant="danger" onClick={() => ask("reject")}>{t("detail.reject")}</Button>}
                {canRequest && (b.status === "DRAFT" || b.status === "PENDING_APPROVAL") && <Button variant="secondary" onClick={() => ask("cancel")}>{t("detail.cancel")}</Button>}
                {["APPROVED", "PROCESSING", "COMPLETED", "PARTIALLY_FAILED"].includes(b.status) && (
                  <Button variant="outline" onClick={() => payoutsApi.pain001(id).catch((e) => notify.error(e))}><Download className="h-4 w-4" aria-hidden /> pain.001</Button>
                )}
              </div>
            }
          />
          <Card><CardBody>
            <DetailList items={[
              [t("batches.status"), <EnumBadge key="s" ns="payouts" value={b.status} />],
              [t("batches.total"), <span key="t" className="ltr-nums">{Object.entries(b.totals).map(([c, v]) => formatMoney(v, c)).join(" · ")}</span>],
              [t("detail.progress"), `${b.succeededCount} / ${b.itemCount} (${b.failedCount} ✕)`],
              [t("batches.createdBy"), b.createdByEmail],
              [t("detail.approvedBy"), [b.firstApprovedByEmail, b.approvedByEmail].filter(Boolean).join(", ") || "—"],
              [t("detail.fourEyes"), b.secondApprovalRequired ? t("detail.twoApprovers") : t("detail.oneApprover")],
              [t("detail.submittedAt"), b.submittedAt ? formatDateTime(b.submittedAt) : "—"],
              [t("detail.completedAt"), b.completedAt ? formatDateTime(b.completedAt) : "—"],
              [t("detail.note"), b.decisionNote],
            ]} />
            {detail.data!.blockedBeneficiaries > 0 && <p className="mt-4 text-sm text-danger">{t("detail.blocked", { count: detail.data!.blockedBeneficiaries })}</p>}
          </CardBody></Card>
          <Card className="overflow-hidden">
            <CardHeader title={t("detail.items")} />
            <DataTable<PayoutItem>
              caption={t("detail.items")}
              rows={detail.data!.items}
              rowKey={(i) => i.id}
              emptyTitle={t("detail.noItems")}
              columns={[
                { key: "n", header: "#", cell: (i) => i.lineNo },
                { key: "b", header: t("beneficiaries.name"), cell: (i) => <>{i.beneficiaryName}<span className="block font-mono text-xs text-muted" dir="ltr">{i.iban}</span></> },
                { key: "a", header: t("single.amount"), end: true, cell: (i) => <span className="ltr-nums">{formatMoney(i.amount, i.currency)}</span> },
                { key: "s", header: t("batches.status"), cell: (i) => <EnumBadge ns="payouts" value={i.status} /> },
                { key: "e", header: "End-to-end ID", cell: (i) => <span className="font-mono text-xs" dir="ltr">{i.endToEndId}</span> },
                { key: "f", header: t("detail.failure"), cell: (i) => i.failureReason ?? (i.beneficiaryBlocked ? t("detail.beneficiaryBlocked") : "—") },
              ]}
            />
          </Card>
        </>
      )}
    </div>
  );
}
