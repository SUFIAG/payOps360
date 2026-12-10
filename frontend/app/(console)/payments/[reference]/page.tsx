"use client";

import { useState } from "react";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import {
  ArrowLeft, ArrowRight, Bot, CircleDot, CreditCard, Download, Lightbulb, MessageSquare, RefreshCw, Route, ShieldAlert, Workflow,
} from "lucide-react";
import { aiApi, paymentsApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { downloadPacs002 } from "@/lib/api/refunds";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { cn, countryName, flag, formatDateTime, formatMoney, formatNumber, timeAgo } from "@/lib/utils";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Label, Select, Skeleton, Textarea,
} from "@/components/ui/primitives";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import { confirmAction } from "@/components/ui/confirm";
import { useEnumLabel } from "@/components/ui/enum-label";
import { PaymentStatusBadge, RiskBadge } from "@/components/ui/status";
import { OpenDisputeDialog, PaymentRefundsCard } from "@/components/refunds/refund-ui";
import { RoutingCard } from "@/components/phase5/routing-result";
import type { Payment, PaymentDetails, PaymentEvent, PaymentScreeningStatus, PaymentStatus } from "@/types/api";

export default function PaymentDetailPage() {
  const params = useParams<{ reference: string }>();
  const reference = safeDecode(params.reference);
  const t = useTranslations("payments.detail");
  const details = useQuery({ queryKey: ["payments", "detail", reference], queryFn: () => paymentsApi.get(reference) });

  return (
    <div className="space-y-5">
      <Link href="/payments" className="inline-flex items-center gap-1.5 text-sm text-muted hover:text-foreground">
        <ArrowLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /> {t("back")}
      </Link>

      {details.isPending && <DetailSkeleton />}
      {details.isError && <ErrorNote message={errorMessage(details.error)} />}
      {details.data && <PaymentView details={details.data} />}
    </div>
  );
}

/** Translated payment-method label; the shared enum table does not cover every method yet. */
function useMethodLabel() {
  const t = useTranslations("payments.methods");
  const label = useEnumLabel();
  return (m?: string | null) => (m && t.has(m) ? t(m) : label("method", m));
}

function safeDecode(value: string) {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
}

function DetailSkeleton() {
  return (
    <div className="space-y-5">
      <Skeleton className="h-36 w-full" />
      <div className="grid gap-5 lg:grid-cols-3">
        <Skeleton className="h-80 lg:col-span-2" />
        <Skeleton className="h-80" />
      </div>
    </div>
  );
}

function PaymentView({ details }: { details: PaymentDetails }) {
  const { payment, timeline } = details;
  return (
    <>
      <SummaryHeader details={details} />
      <div className="grid gap-5 lg:grid-cols-3">
        <div className="space-y-5 lg:col-span-2">
          <AiExplanation reference={payment.reference} />
          <TimelineCard events={timeline} />
          <PaymentRefundsCard payment={payment} />
          <RoutingCard reference={payment.reference} />
        </div>
        <RiskCard payment={payment} />
      </div>
    </>
  );
}

// ------------------------------------------------------------------ header
function SummaryHeader({ details }: { details: PaymentDetails }) {
  const { payment: p } = details;
  const t = useTranslations("payments.detail");
  const method = useMethodLabel();
  const canWrite = usePermission("PAYMENT_WRITE");
  const latency = p.latencyMs !== undefined ? t("ms", { value: formatNumber(p.latencyMs) }) : "—";
  return (
    <Card>
      <CardBody className="space-y-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <p className="font-mono text-xs text-muted" dir="ltr">{p.reference}{p.merchantReference && ` · ${p.merchantReference}`}</p>
            <div className="mt-1 flex flex-wrap items-center gap-3">
              <h1 className="font-display text-3xl font-semibold tracking-tight tabular-nums"><span className="ltr-nums">{formatMoney(p.amount, p.currency)}</span></h1>
              <PaymentStatusBadge status={p.status} />
              {p.stuck && <Badge tone="amber" dot>{t("stuck")}</Badge>}
              {p.screeningStatus && <ScreeningBadge status={p.screeningStatus} />}
            </div>
            <p className="mt-1 text-xs text-muted">{t("created", { date: formatDateTime(p.createdAt), ago: timeAgo(p.statusChangedAt) })}</p>
          </div>
          <div className="flex flex-col items-end gap-2">
            {canWrite && <PaymentActions details={details} />}
            <ComplianceActions payment={p} />
          </div>
        </div>

        {p.failureMessage && (
          <ErrorNote message={`${p.failureCode ? `${p.failureCode}: ` : ""}${p.failureMessage}`} />
        )}

        <dl className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-6">
          <Fact label={t("provider")} value={<>{p.providerName} <span className="font-mono text-xs text-muted" dir="ltr">{p.providerCode}</span></>} />
          <Fact label={t("customer")} value={<span className="font-mono text-xs" dir="ltr">{p.customerRef}</span>} />
          <Fact
            label={t("method")}
            value={<span className="inline-flex items-center gap-1.5"><CreditCard className="h-3.5 w-3.5 text-muted" aria-hidden />{method(p.method)}{p.cardLast4 && <span className="ltr-nums" dir="ltr">•••• {p.cardLast4}</span>}</span>}
          />
          <Fact label={t("country")} value={<><span aria-hidden>{flag(p.country)}</span> {countryName(p.country)}</>} />
          <Fact label={t("risk")} value={<RiskBadge level={p.riskLevel} score={p.riskScore} />} />
          <Fact label={t("latencyRetries")} value={<span className="ltr-nums">{t("latencyValue", { latency, retries: p.retryCount })}</span>} />
        </dl>
      </CardBody>
    </Card>
  );
}

const screeningTone: Record<PaymentScreeningStatus, "green" | "amber" | "red" | "gray"> = {
  CLEAR: "green", POTENTIAL_MATCH: "amber", CONFIRMED_MATCH: "red", NOT_SCREENED: "gray",
};
function ScreeningBadge({ status }: { status: PaymentScreeningStatus }) {
  const t = useTranslations("payments.compliance");
  return (
    <Badge tone={screeningTone[status]} dot>
      <span className="sr-only">{t("screening")}: </span>{t(`screeningStatus.${status}`)}
    </Badge>
  );
}

/** ISO 20022 export for everyone who can read the payment; dispute opening for DISPUTE_MANAGE on settled payments. */
function ComplianceActions({ payment }: { payment: Payment }) {
  const t = useTranslations("payments.compliance");
  const canDispute = usePermission("DISPUTE_MANAGE");
  const [downloading, setDownloading] = useState(false);
  const download = async () => {
    setDownloading(true);
    try {
      await downloadPacs002(payment.reference);
    } catch (e) {
      notify.error(e, t("downloadFailed"));
    } finally {
      setDownloading(false);
    }
  };
  return (
    <div className="flex flex-wrap justify-end gap-2">
      {canDispute && payment.status === "SETTLED" && (
        <OpenDisputeDialog paymentReference={payment.reference} currency={payment.currency} size="sm" />
      )}
      <Button variant="ghost" size="sm" onClick={download} loading={downloading}>
        {!downloading && <Download className="h-4 w-4" aria-hidden />} {t("downloadPacs002")}
      </Button>
    </div>
  );
}

function Fact({ label, value }: { label: string; value: React.ReactNode }) {
  return (
    <div>
      <dt className="text-[11px] uppercase tracking-wider text-muted">{label}</dt>
      <dd className="mt-1 text-sm">{value}</dd>
    </div>
  );
}

// ------------------------------------------------------------------ actions
function useInvalidatePayment(reference: string) {
  const qc = useQueryClient();
  return () => {
    qc.invalidateQueries({ queryKey: ["payments"] });
    qc.invalidateQueries({ queryKey: ["ai", "explain", reference] });
  };
}

function PaymentActions({ details }: { details: PaymentDetails }) {
  const { payment, allowedTransitions, retryable } = details;
  const t = useTranslations("payments.actions");
  const invalidate = useInvalidatePayment(payment.reference);
  const retry = useMutation({
    mutationFn: () => paymentsApi.retry(payment.reference),
    onSuccess: () => {
      invalidate();
      notify.success(t("retried", { reference: payment.reference }));
    },
    onError: (e) => notify.error(e),
  });
  const askRetry = async () => {
    const ok = await confirmAction({
      title: t("retryTitle", { reference: payment.reference }),
      description: t("retryDescription"),
      confirmLabel: t("retry"),
    });
    if (ok) retry.mutate();
  };

  return (
    <div className="flex flex-col items-end gap-2">
      <div className="flex flex-wrap gap-2">
        {retryable && (
          <Button variant="outline" onClick={askRetry} loading={retry.isPending}>
            <RefreshCw className="h-4 w-4" aria-hidden /> {t("retry")}
          </Button>
        )}
        {allowedTransitions.length > 0 && <ChangeStatusDialog reference={payment.reference} options={allowedTransitions} />}
      </div>
    </div>
  );
}

function ChangeStatusDialog({ reference, options }: { reference: string; options: PaymentStatus[] }) {
  const [open, setOpen] = useState(false);
  const [status, setStatus] = useState<PaymentStatus>(options[0]);
  const [reason, setReason] = useState("");
  const t = useTranslations("payments.actions");
  const tc = useTranslations("common.actions");
  const label = useEnumLabel();
  const invalidate = useInvalidatePayment(reference);
  const change = useMutation({
    mutationFn: () => paymentsApi.changeStatus(reference, status, reason.trim() || undefined),
    onSuccess: (updated) => {
      invalidate();
      notify.success(t("changed", { status: label("paymentStatus", updated?.status ?? status) }));
      setOpen(false);
      setReason("");
    },
  });

  const show = () => {
    setStatus(options[0]);
    change.reset();
    setOpen(true);
  };

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button variant="secondary" onClick={show}>
        <Workflow className="h-4 w-4" aria-hidden /> {t("changeStatus")}
      </Button>
      <DialogContent title={t("changeTitle")} description={t("changeDescription", { reference })}>
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            change.mutate();
          }}
        >
          <div>
            <Label htmlFor="new-status">{t("newStatus")}</Label>
            <Select id="new-status" className="w-full" value={status} onChange={(e) => setStatus(e.target.value as PaymentStatus)}>
              {options.map((s) => <option key={s} value={s}>{label("paymentStatus", s)}</option>)}
            </Select>
          </div>
          <div>
            <Label htmlFor="reason">{t("reason")}</Label>
            <Textarea id="reason" value={reason} onChange={(e) => setReason(e.target.value)} placeholder={t("reasonPlaceholder")} />
          </div>
          <ErrorNote message={change.isError ? errorMessage(change.error) : null} />
          <div className="flex justify-end gap-2">
            <DialogClose asChild>
              <Button type="button" variant="ghost">{tc("cancel")}</Button>
            </DialogClose>
            <Button type="submit" loading={change.isPending}>{t("confirmChange")}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

// ------------------------------------------------------------------ AI explanation
function AiExplanation({ reference }: { reference: string }) {
  const insight = useQuery({
    queryKey: ["ai", "explain", reference],
    queryFn: () => aiApi.explainPayment(reference),
    staleTime: 5 * 60_000,
  });
  const d = insight.data;
  const t = useTranslations("payments.ai");
  const label = useEnumLabel();

  return (
    <Card className="border-jade-500/20">
      <CardHeader
        title={t("title")}
        subtitle={t("subtitle")}
        icon={<Bot className="h-4 w-4" aria-hidden />}
        actions={d && <Badge tone="jade">{d.engine}</Badge>}
      />
      <CardBody className="space-y-4">
        {insight.isPending && (
          <div className="space-y-2" aria-busy="true" aria-label={t("generating")}>
            <Skeleton className="h-4 w-full" />
            <Skeleton className="h-4 w-11/12" />
            <Skeleton className="h-4 w-3/4" />
            <div className="grid gap-3 pt-2 sm:grid-cols-2">
              <Skeleton className="h-16" />
              <Skeleton className="h-16" />
            </div>
          </div>
        )}
        {insight.isError && <ErrorNote message={errorMessage(insight.error)} />}
        {d && (
          <>
            <p className="text-sm leading-relaxed">{d.narrative}</p>
            {d.failureCategory && (
              <div className="flex flex-wrap items-center gap-2 text-sm">
                <Badge tone="red">{label("failureCategory", d.failureCategory)}</Badge>
                {d.failureMeaning && <span className="text-muted">{d.failureMeaning}</span>}
              </div>
            )}
            <div className="grid gap-3 sm:grid-cols-2">
              <Advice
                icon={<RefreshCw className="h-4 w-4" aria-hidden />}
                title={d.retryRecommended ? t("retryRecommended") : t("doNotRetry")}
                tone={d.retryRecommended ? "good" : "warn"}
              >
                {d.retryAdvice}
              </Advice>
              {d.suggestedProvider && (
                <Advice icon={<Route className="h-4 w-4" aria-hidden />} title={t("suggestedProvider")}>
                  <span className="font-mono" dir="ltr">{d.suggestedProvider}</span>
                </Advice>
              )}
              {d.operatorAction && (
                <Advice icon={<Lightbulb className="h-4 w-4" aria-hidden />} title={t("operatorAction")}>{d.operatorAction}</Advice>
              )}
              {d.customerMessage && (
                <Advice icon={<MessageSquare className="h-4 w-4" aria-hidden />} title={t("customerMessage")}>{t("quoted", { text: d.customerMessage })}</Advice>
              )}
            </div>
            <p className="text-[11px] text-muted">{t("generated", { ago: timeAgo(d.generatedAt) })}</p>
          </>
        )}
      </CardBody>
    </Card>
  );
}

function Advice({ icon, title, tone, children }: { icon: React.ReactNode; title: string; tone?: "good" | "warn"; children: React.ReactNode }) {
  return (
    <div className="rounded-xl border border-border bg-surface-2/50 p-3">
      <p className={cn("mb-1 flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider", tone === "warn" ? "text-warning" : "text-jade-400")}>
        {icon}{title}
      </p>
      <p className="text-sm">{children}</p>
    </div>
  );
}

// ------------------------------------------------------------------ timeline
function TimelineCard({ events }: { events: PaymentEvent[] }) {
  const t = useTranslations("payments.timeline");
  return (
    <Card>
      <CardHeader title={t("title")} subtitle={t("events", { count: events.length })} icon={<CircleDot className="h-4 w-4" aria-hidden />} />
      <CardBody>
        {events.length === 0 ? (
          <Empty title={t("empty")} />
        ) : (
          <ol className="relative ms-2 border-s border-border">
            {events.map((e, i) => {
              const failed = e.toStatus === "FAILED" || e.toStatus === "RETRY_FAILED" || e.toStatus === "CHARGEBACK";
              const latest = i === events.length - 1;
              return (
                <li key={`${e.occurredAt}-${i}`} className="relative pb-5 ps-6 last:pb-0">
                  <span
                    className={cn(
                      "absolute -start-[7px] top-1 h-3.5 w-3.5 rounded-full border-2 border-[var(--bg)]",
                      failed ? "bg-danger" : latest ? "bg-jade-500 ring-4 ring-jade-500/20" : "bg-ink-300",
                    )}
                    aria-hidden
                  />
                  <div className="flex flex-wrap items-center gap-2">
                    {e.fromStatus && <><PaymentStatusBadge status={e.fromStatus} /><ArrowRight className="h-3.5 w-3.5 text-muted rtl:rotate-180" aria-hidden /></>}
                    <PaymentStatusBadge status={e.toStatus} />
                    {e.errorCode && <Badge tone="red" className="font-mono">{e.errorCode}</Badge>}
                  </div>
                  {e.reason && <p className="mt-1 text-sm">{e.reason}</p>}
                  <p className="mt-0.5 text-xs text-muted">
                    {formatDateTime(e.occurredAt)}{e.actor && <> · {t("by", { actor: e.actor })}</>}
                  </p>
                </li>
              );
            })}
          </ol>
        )}
      </CardBody>
    </Card>
  );
}

// ------------------------------------------------------------------ risk
function RiskCard({ payment }: { payment: Payment }) {
  const pct = Math.max(0, Math.min(100, payment.riskScore));
  const t = useTranslations("payments.risk");
  const color = payment.riskLevel === "LOW" ? "bg-jade-500" : payment.riskLevel === "MEDIUM" ? "bg-warning" : "bg-danger";
  return (
    <Card className="h-fit">
      <CardHeader title={t("title")} icon={<ShieldAlert className="h-4 w-4" aria-hidden />} actions={<RiskBadge level={payment.riskLevel} />} />
      <CardBody className="space-y-4">
        <div>
          <div className="mb-1 flex justify-between text-xs text-muted">
            <span>{t("score")}</span>
            <span className="tabular-nums text-foreground ltr-nums">{t("scoreValue", { score: formatNumber(payment.riskScore) })}</span>
          </div>
          <div className="h-2 rounded-full bg-surface-2" role="meter" aria-valuenow={pct} aria-valuemin={0} aria-valuemax={100} aria-label={t("score")}>
            <div className={cn("h-2 rounded-full", color)} style={{ width: `${pct}%` }} />
          </div>
        </div>
        {payment.riskFactors.length === 0 ? (
          <p className="text-sm text-muted">{t("none")}</p>
        ) : (
          <ul className="space-y-2">
            {payment.riskFactors.map((f) => (
              <li key={f} className="flex items-start gap-2 text-sm">
                <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" aria-hidden />
                <span>{f}</span>
              </li>
            ))}
          </ul>
        )}
      </CardBody>
    </Card>
  );
}
