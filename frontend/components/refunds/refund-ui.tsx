"use client";

import { useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ChevronLeft, ChevronRight, Gavel, Undo2 } from "lucide-react";
import { ApiRequestError, errorMessage } from "@/lib/api/client";
import { disputesApi, refundsApi } from "@/lib/api/refunds";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { cn, formatDate, formatDateTime, formatMoney, formatNumber } from "@/lib/utils";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, Skeleton, Textarea, type Tone,
} from "@/components/ui/primitives";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import type { Dispute, DisputeStatus, Payment, Refund, RefundStatus } from "@/types/api";

export const REFUND_STATUSES: RefundStatus[] = ["REQUESTED", "APPROVED", "SUBMITTED", "SUCCEEDED", "FAILED", "REJECTED"];
export const DISPUTE_STATUSES: DisputeStatus[] = ["OPEN", "EVIDENCE_SUBMITTED", "WON", "LOST", "ACCEPTED"];
export const MAX_EVIDENCE_NOTE = 4000;

const refundTone: Record<RefundStatus, Tone> = {
  REQUESTED: "amber", APPROVED: "blue", SUBMITTED: "blue", SUCCEEDED: "green", FAILED: "red", REJECTED: "gray",
};
export function RefundStatusBadge({ status }: { status: RefundStatus }) {
  const t = useTranslations("refunds.status");
  return <Badge tone={refundTone[status]} dot>{t(status)}</Badge>;
}

const disputeTone: Record<DisputeStatus, Tone> = {
  OPEN: "amber", EVIDENCE_SUBMITTED: "blue", WON: "green", LOST: "red", ACCEPTED: "red",
};
export function DisputeStatusBadge({ status }: { status: DisputeStatus }) {
  const t = useTranslations("disputes.status");
  return <Badge tone={disputeTone[status]} dot>{t(status)}</Badge>;
}

export function isOpenDispute(status: DisputeStatus) {
  return status === "OPEN" || status === "EVIDENCE_SUBMITTED";
}

/** Error text for refund/dispute calls: this feature's own translations first, then the shared ones. */
export function useCaseError(ns: "refunds" | "disputes") {
  const t = useTranslations(`${ns}.errors`);
  return (error: unknown) => {
    const code = error instanceof ApiRequestError ? error.error.code : undefined;
    return code && t.has(code) ? t(code) : errorMessage(error);
  };
}

/** Sum still claimed against the payment: everything but rejected and failed refunds. */
export function remainingRefundable(paymentAmount: number, refunds: Refund[]) {
  const committed = refunds
    .filter((r) => r.status !== "REJECTED" && r.status !== "FAILED")
    .reduce((sum, r) => sum + r.amount, 0);
  return Math.max(0, Math.round((paymentAmount - committed) * 100) / 100);
}

/** Who requested a refund: the user's email, or "Provider" for provider-reported refunds. */
export function useActorLabel() {
  const t = useTranslations("refunds");
  return (email?: string | null) => (!email ? "—" : email === "provider" ? t("provider") : email);
}

// ------------------------------------------------------------------ due date
/** Due-by date with urgency: red once overdue, amber within three days. Only open disputes are highlighted. */
export function DueBy({ dispute }: { dispute: Dispute }) {
  const t = useTranslations("disputes.due");
  const [now] = useState(() => Date.now());
  if (!dispute.dueBy) return <span className="text-muted">—</span>;
  const days = (new Date(dispute.dueBy).getTime() - now) / 86_400_000;
  const open = isOpenDispute(dispute.status);
  const overdue = open && days < 0;
  const soon = open && !overdue && days < 3;
  return (
    <span className={cn("inline-flex flex-wrap items-center gap-1.5 whitespace-nowrap", overdue && "text-danger", soon && "text-warning")}>
      <span title={formatDateTime(dispute.dueBy)}>{formatDate(dispute.dueBy)}</span>
      {overdue && <Badge tone="red">{t("overdue")}</Badge>}
      {soon && <Badge tone="amber">{t("soon", { days: Math.max(0, Math.ceil(days)) })}</Badge>}
    </span>
  );
}

// ------------------------------------------------------------------ request refund
export function RequestRefundDialog({ payment, remaining }: { payment: Payment; remaining: number }) {
  const t = useTranslations("refunds.request");
  const tc = useTranslations("common.actions");
  const message = useCaseError("refunds");
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [amount, setAmount] = useState("");
  const [reason, setReason] = useState("");
  const [invalid, setInvalid] = useState(false);
  const request = useMutation({
    mutationFn: () => refundsApi.request(payment.reference, Number(amount), reason.trim() || undefined),
    onSuccess: (r) => {
      qc.invalidateQueries({ queryKey: ["refunds"] });
      qc.invalidateQueries({ queryKey: ["payments", "detail", payment.reference] });
      notify.success(t("requested", { amount: formatMoney(r.amount, r.currency) }));
      setOpen(false);
    },
  });

  const show = () => {
    setAmount(String(remaining));
    setReason("");
    setInvalid(false);
    request.reset();
    setOpen(true);
  };

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    const value = Number(amount);
    if (!Number.isFinite(value) || value <= 0 || value > remaining) {
      setInvalid(true);
      return;
    }
    setInvalid(false);
    request.mutate();
  };

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button variant="secondary" size="sm" onClick={show} disabled={remaining <= 0} title={remaining <= 0 ? t("nothingRemaining") : undefined}>
        <Undo2 className="h-4 w-4" aria-hidden /> {t("button")}
      </Button>
      <DialogContent title={t("title")} description={t("description", { reference: payment.reference })}>
        <form className="space-y-4" onSubmit={submit} noValidate>
          <div>
            <Label htmlFor="refund-amount">{t("amount", { currency: payment.currency })}</Label>
            <Input
              id="refund-amount"
              type="number"
              inputMode="decimal"
              min="0.01"
              step="0.01"
              max={remaining}
              dir="ltr"
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              aria-invalid={invalid}
              aria-describedby="refund-amount-hint"
              required
            />
            <p id="refund-amount-hint" className={cn("mt-1 text-xs", invalid ? "text-danger" : "text-muted")}>
              {invalid ? t("invalidAmount", { remaining: formatMoney(remaining, payment.currency) }) : t("amountHint", { remaining: formatMoney(remaining, payment.currency) })}
            </p>
          </div>
          <div>
            <Label htmlFor="refund-reason">{t("reason")}</Label>
            <Textarea id="refund-reason" maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} placeholder={t("reasonPlaceholder")} />
          </div>
          <p className="text-xs text-muted">{t("fourEyesNote")}</p>
          <ErrorNote message={request.isError ? message(request.error) : null} />
          <div className="flex justify-end gap-2">
            <DialogClose asChild>
              <Button type="button" variant="ghost">{tc("cancel")}</Button>
            </DialogClose>
            <Button type="submit" loading={request.isPending}>{t("submit")}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

// ------------------------------------------------------------------ open dispute
/** Opens a chargeback dispute; navigates to it on success. Pass a reference to fix the payment. */
export function OpenDisputeDialog({ paymentReference, currency, size = "md" }: {
  paymentReference?: string; currency?: string; size?: "sm" | "md";
}) {
  const t = useTranslations("disputes.open");
  const tc = useTranslations("common.actions");
  const message = useCaseError("disputes");
  const qc = useQueryClient();
  const router = useRouter();
  const [open, setOpen] = useState(false);
  const [reference, setReference] = useState(paymentReference ?? "");
  const [reasonCode, setReasonCode] = useState("");
  const [amount, setAmount] = useState("");
  const [dueBy, setDueBy] = useState("");
  const create = useMutation({
    mutationFn: () => disputesApi.open({
      paymentReference: reference.trim(),
      reasonCode: reasonCode.trim(),
      amount: amount.trim() ? Number(amount) : undefined,
      // End of the chosen day in the browser's zone.
      dueBy: dueBy ? new Date(`${dueBy}T23:59:59`).toISOString() : undefined,
    }),
    onSuccess: (d) => {
      qc.invalidateQueries({ queryKey: ["disputes"] });
      qc.invalidateQueries({ queryKey: ["payments", "detail", d.paymentReference] });
      notify.success(t("opened", { id: d.id }));
      setOpen(false);
      router.push(`/disputes/${d.id}`);
    },
  });

  const show = () => {
    setReference(paymentReference ?? "");
    setReasonCode("");
    setAmount("");
    setDueBy("");
    create.reset();
    setOpen(true);
  };

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button variant="secondary" size={size} onClick={show}>
        <Gavel className="h-4 w-4" aria-hidden /> {t("button")}
      </Button>
      <DialogContent title={t("title")} description={t("description")}>
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            create.mutate();
          }}
        >
          <div>
            <Label htmlFor="dispute-payment">{t("paymentReference")}</Label>
            <Input
              id="dispute-payment"
              dir="ltr"
              className="font-mono"
              maxLength={40}
              value={reference}
              readOnly={!!paymentReference}
              onChange={(e) => setReference(e.target.value)}
              required
            />
          </div>
          <div>
            <Label htmlFor="dispute-reason">{t("reasonCode")}</Label>
            <Input id="dispute-reason" maxLength={100} value={reasonCode} onChange={(e) => setReasonCode(e.target.value)} placeholder={t("reasonCodePlaceholder")} required />
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <Label htmlFor="dispute-amount">{currency ? t("amountIn", { currency }) : t("amount")}</Label>
              <Input id="dispute-amount" type="number" inputMode="decimal" min="0.01" step="0.01" dir="ltr" value={amount}
                onChange={(e) => setAmount(e.target.value)} aria-describedby="dispute-amount-hint" />
              <p id="dispute-amount-hint" className="mt-1 text-xs text-muted">{t("amountHint")}</p>
            </div>
            <div>
              <Label htmlFor="dispute-due">{t("dueBy")}</Label>
              <Input id="dispute-due" type="date" dir="ltr" value={dueBy} onChange={(e) => setDueBy(e.target.value)} />
            </div>
          </div>
          <ErrorNote message={create.isError ? message(create.error) : null} />
          <div className="flex justify-end gap-2">
            <DialogClose asChild>
              <Button type="button" variant="ghost">{tc("cancel")}</Button>
            </DialogClose>
            <Button type="submit" loading={create.isPending} disabled={!reference.trim() || !reasonCode.trim()}>{t("submit")}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

// ------------------------------------------------------------------ payment refunds card
/** Refunds of one payment, with "Request refund" for REFUND_REQUEST users on settled payments. */
export function PaymentRefundsCard({ payment }: { payment: Payment }) {
  const t = useTranslations("refunds.card");
  const tt = useTranslations("refunds.table");
  const actor = useActorLabel();
  const canRequest = usePermission("REFUND_REQUEST");
  const refunds = useQuery({
    queryKey: ["refunds", "payment", payment.reference],
    queryFn: () => refundsApi.forPayment(payment.reference),
  });
  const remaining = refunds.data ? remainingRefundable(payment.amount, refunds.data) : 0;

  return (
    <Card>
      <CardHeader
        title={t("title")}
        subtitle={refunds.data ? t("remaining", { amount: formatMoney(remaining, payment.currency) }) : undefined}
        icon={<Undo2 className="h-4 w-4" aria-hidden />}
        actions={canRequest && payment.status === "SETTLED" && refunds.data ? <RequestRefundDialog payment={payment} remaining={remaining} /> : undefined}
      />
      <CardBody>
        {refunds.isPending && <Skeleton className="h-16 w-full" />}
        {refunds.isError && <ErrorNote message={errorMessage(refunds.error)} />}
        {refunds.data && refunds.data.length === 0 && <Empty title={t("empty")} hint={payment.status === "SETTLED" ? undefined : t("onlySettled")} />}
        {refunds.data && refunds.data.length > 0 && (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <caption className="sr-only">{t("title")}</caption>
              <thead>
                <tr className="border-b border-border text-xs uppercase tracking-wider text-muted">
                  <th scope="col" className="px-3 py-2 text-start font-medium">{tt("requested")}</th>
                  <th scope="col" className="px-3 py-2 text-end font-medium">{tt("amount")}</th>
                  <th scope="col" className="px-3 py-2 text-start font-medium">{tt("status")}</th>
                  <th scope="col" className="px-3 py-2 text-start font-medium">{tt("requestedBy")}</th>
                  <th scope="col" className="px-3 py-2 text-start font-medium">{tt("approvedBy")}</th>
                  <th scope="col" className="px-3 py-2 text-start font-medium">{tt("reason")}</th>
                </tr>
              </thead>
              <tbody>
                {refunds.data.map((r) => (
                  <tr key={r.id} className="border-b border-border/60 last:border-0">
                    <td className="px-3 py-2 whitespace-nowrap text-muted">{formatDateTime(r.createdAt)}</td>
                    <td className="px-3 py-2 text-end tabular-nums"><span className="ltr-nums">{formatMoney(r.amount, r.currency)}</span></td>
                    <td className="px-3 py-2"><RefundStatusBadge status={r.status} /></td>
                    <td className="px-3 py-2">{actor(r.requestedByEmail)}</td>
                    <td className="px-3 py-2">{actor(r.approvedByEmail)}</td>
                    <td className="px-3 py-2 text-muted">
                      {r.reason || "—"}
                      {r.failureReason && <span className="block text-xs text-danger">{r.failureReason}</span>}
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

/** Link to a payment's detail page. */
export function PaymentLink({ reference }: { reference: string }) {
  return (
    <Link href={`/payments/${encodeURIComponent(reference)}`} className="font-mono text-xs text-jade-400 hover:underline" dir="ltr">
      {reference}
    </Link>
  );
}

// ------------------------------------------------------------------ pagination
export function CasePagination({ page, totalPages, totalItems, size, fetching, onPage }: {
  page: number; totalPages: number; totalItems: number; size: number; fetching: boolean; onPage: (p: number) => void;
}) {
  const t = useTranslations("refunds.pagination");
  const first = totalItems === 0 ? 0 : page * size + 1;
  const last = Math.min((page + 1) * size, totalItems);
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border px-4 py-3 text-xs text-muted">
      <span>
        {t("range", { from: formatNumber(first), to: formatNumber(last), total: formatNumber(totalItems) })}
        {fetching && <span className="ms-2 animate-pulse text-jade-400">{t("refreshing")}</span>}
      </span>
      <div className="flex items-center gap-2">
        <Button variant="secondary" size="sm" onClick={() => onPage(page - 1)} disabled={page <= 0} aria-label={t("previousPage")}>
          <ChevronLeft className="h-4 w-4 rtl:rotate-180" aria-hidden />
        </Button>
        <span>{t("page", { page: formatNumber(page + 1), pages: formatNumber(Math.max(totalPages, 1)) })}</span>
        <Button variant="secondary" size="sm" onClick={() => onPage(page + 1)} disabled={page + 1 >= totalPages} aria-label={t("nextPage")}>
          <ChevronRight className="h-4 w-4 rtl:rotate-180" aria-hidden />
        </Button>
      </div>
    </div>
  );
}
