"use client";

import { useState } from "react";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Check, Undo2, X } from "lucide-react";
import { ApiRequestError, errorMessage } from "@/lib/api/client";
import { refundsApi } from "@/lib/api/refunds";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatMoney } from "@/lib/utils";
import {
  Button, Card, Empty, ErrorNote, Label, PageHeader, Segmented, Skeleton, Textarea,
} from "@/components/ui/primitives";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import { confirmAction } from "@/components/ui/confirm";
import {
  CasePagination, PaymentLink, REFUND_STATUSES, RefundStatusBadge, useActorLabel, useCaseError,
} from "@/components/refunds/refund-ui";
import type { Refund, RefundStatus } from "@/types/api";

const PAGE_SIZE = 25;
type Tab = RefundStatus | "ALL";

export default function RefundsPage() {
  const t = useTranslations("refunds");
  const [tab, setTab] = useState<Tab>("REQUESTED");
  const [page, setPage] = useState(0);
  const refunds = useQuery({
    queryKey: ["refunds", "list", tab, page],
    queryFn: () => refundsApi.list({ status: tab === "ALL" ? undefined : tab, page, size: PAGE_SIZE }),
    placeholderData: keepPreviousData,
  });

  const tabs: { value: Tab; label: string }[] = [
    ...REFUND_STATUSES.map((s) => ({ value: s as Tab, label: t(`status.${s}`) })),
    { value: "ALL", label: t("tabs.all") },
  ];

  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      <div className="overflow-x-auto" role="group" aria-label={t("tabs.label")}>
        <Segmented value={tab} options={tabs} onChange={(v) => { setTab(v); setPage(0); }} />
      </div>
      <ErrorNote message={refunds.isError ? errorMessage(refunds.error) : null} />
      <Card className="overflow-hidden">
        <RefundsTable rows={refunds.data?.items} loading={refunds.isPending} />
        {refunds.data && (
          <CasePagination
            page={refunds.data.page}
            totalPages={refunds.data.totalPages}
            totalItems={refunds.data.totalItems}
            size={refunds.data.size}
            fetching={refunds.isFetching}
            onPage={setPage}
          />
        )}
      </Card>
    </div>
  );
}

function RefundsTable({ rows, loading }: { rows?: Refund[]; loading: boolean }) {
  const t = useTranslations("refunds");
  const actor = useActorLabel();
  const canApprove = usePermission("REFUND_APPROVE");
  if (loading) {
    return (
      <div className="space-y-2 p-5">
        {Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}
      </div>
    );
  }
  if (!rows?.length) {
    return <Empty icon={<Undo2 className="h-6 w-6" aria-hidden />} title={t("empty.title")} hint={t("empty.hint")} />;
  }
  const th = "px-4 py-3 font-medium text-start";
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[1000px] text-sm">
        <caption className="sr-only">{t("table.caption")}</caption>
        <thead>
          <tr className="border-b border-border text-xs uppercase tracking-wider text-muted">
            <th scope="col" className={th}>{t("table.payment")}</th>
            <th scope="col" className="px-4 py-3 text-end font-medium">{t("table.amount")}</th>
            <th scope="col" className={th}>{t("table.status")}</th>
            <th scope="col" className={th}>{t("table.requestedBy")}</th>
            <th scope="col" className={th}>{t("table.approvedBy")}</th>
            <th scope="col" className={th}>{t("table.reason")}</th>
            <th scope="col" className={th}>{t("table.requested")}</th>
            <th scope="col" className={th}>{t("table.decided")}</th>
            {canApprove && <th scope="col" className="px-4 py-3 text-end font-medium">{t("table.actions")}</th>}
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.id} className="border-b border-border/60 transition-colors hover:bg-surface-2/60">
              <td className="px-4 py-2.5"><PaymentLink reference={r.paymentReference} /></td>
              <td className="px-4 py-2.5 text-end font-medium tabular-nums"><span className="ltr-nums">{formatMoney(r.amount, r.currency)}</span></td>
              <td className="px-4 py-2.5"><RefundStatusBadge status={r.status} /></td>
              <td className="px-4 py-2.5">{actor(r.requestedByEmail)}</td>
              <td className="px-4 py-2.5">{actor(r.approvedByEmail)}</td>
              <td className="max-w-[16rem] px-4 py-2.5 text-muted">
                <span className="line-clamp-2">{r.reason || "—"}</span>
                {r.failureReason && <span className="block text-xs text-danger">{r.failureReason}</span>}
              </td>
              <td className="px-4 py-2.5 whitespace-nowrap text-muted">{formatDateTime(r.createdAt)}</td>
              <td className="px-4 py-2.5 whitespace-nowrap text-muted">{r.decidedAt ? formatDateTime(r.decidedAt) : "—"}</td>
              {canApprove && (
                <td className="px-4 py-2.5 text-end">
                  {r.status === "REQUESTED" && <DecisionButtons refund={r} />}
                </td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function useDecisionError() {
  const t = useTranslations("refunds");
  const message = useCaseError("refunds");
  return (error: unknown) => {
    if (error instanceof ApiRequestError && error.error.code === "FOUR_EYES_REQUIRED") {
      notify.error(new Error(t("errors.fourEyesHint")), t("errors.FOUR_EYES_REQUIRED"));
      return;
    }
    notify.error(new Error(message(error)));
  };
}

function DecisionButtons({ refund }: { refund: Refund }) {
  const t = useTranslations("refunds.actions");
  const qc = useQueryClient();
  const onError = useDecisionError();
  const amount = formatMoney(refund.amount, refund.currency);
  const approve = useMutation({
    mutationFn: () => refundsApi.approve(refund.id),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["refunds"] });
      qc.invalidateQueries({ queryKey: ["payments", "detail", refund.paymentReference] });
      notify.success(t("approved", { amount, reference: refund.paymentReference }));
    },
    onError,
  });
  const askApprove = async () => {
    const ok = await confirmAction({
      title: t("approveTitle", { amount }),
      description: t("approveDescription", { reference: refund.paymentReference }),
      confirmLabel: t("approve"),
    });
    if (ok) approve.mutate();
  };
  return (
    <div className="inline-flex gap-2">
      <Button size="sm" onClick={askApprove} loading={approve.isPending} aria-label={t("approveAria", { amount, reference: refund.paymentReference })}>
        <Check className="h-3.5 w-3.5" aria-hidden /> {t("approve")}
      </Button>
      <RejectDialog refund={refund} />
    </div>
  );
}

function RejectDialog({ refund }: { refund: Refund }) {
  const t = useTranslations("refunds.actions");
  const tc = useTranslations("common.actions");
  const qc = useQueryClient();
  const onError = useDecisionError();
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState("");
  const amount = formatMoney(refund.amount, refund.currency);
  const reject = useMutation({
    mutationFn: () => refundsApi.reject(refund.id, reason.trim() || undefined),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["refunds"] });
      qc.invalidateQueries({ queryKey: ["payments", "detail", refund.paymentReference] });
      notify.success(t("rejected", { amount, reference: refund.paymentReference }));
      setOpen(false);
    },
    onError,
  });
  const fieldId = `reject-reason-${refund.id}`;
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button
        variant="secondary"
        size="sm"
        onClick={() => { setReason(""); setOpen(true); }}
        aria-label={t("rejectAria", { amount, reference: refund.paymentReference })}
      >
        <X className="h-3.5 w-3.5" aria-hidden /> {t("reject")}
      </Button>
      <DialogContent title={t("rejectTitle", { amount })} description={t("rejectDescription", { reference: refund.paymentReference })}>
        <form
          className="space-y-4 text-start"
          onSubmit={(e) => {
            e.preventDefault();
            reject.mutate();
          }}
        >
          <div>
            <Label htmlFor={fieldId}>{t("rejectReason")}</Label>
            <Textarea id={fieldId} maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} placeholder={t("rejectReasonPlaceholder")} />
          </div>
          <div className="flex justify-end gap-2">
            <DialogClose asChild>
              <Button type="button" variant="ghost">{tc("cancel")}</Button>
            </DialogClose>
            <Button type="submit" variant="danger" loading={reject.isPending}>{t("confirmReject")}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
