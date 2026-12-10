"use client";

import { useState } from "react";
import Link from "next/link";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Check, Download, Lock, Receipt } from "lucide-react";
import { billingApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { confirmAction } from "@/components/ui/confirm";
import { Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, PageHeader, Skeleton } from "@/components/ui/primitives";
import { cn, formatDate, formatMinor, formatNumber } from "@/lib/utils";
import type { Plan, Statement, UsageMetric } from "@/types/api";

const METRICS: { metric: UsageMetric; usage: "payments" | "aiTokens" | "seats"; limit: (p: Plan) => number | null }[] = [
  { metric: "PAYMENTS", usage: "payments", limit: (p) => p.includedPayments },
  { metric: "SEATS", usage: "seats", limit: (p) => p.seatLimit },
  { metric: "AI_TOKENS", usage: "aiTokens", limit: (p) => p.aiTokenLimit },
];

export default function BillingPage() {
  const t = useTranslations("billing");
  const ti = useTranslations("invoices");
  const canManage = usePermission("BILLING_MANAGE");
  const queryClient = useQueryClient();
  const overview = useQuery({ queryKey: ["billing", "overview"], queryFn: billingApi.overview, enabled: canManage });
  const plans = useQuery({ queryKey: ["billing", "plans"], queryFn: billingApi.plans });
  const history = useQuery({ queryKey: ["billing", "history"], queryFn: billingApi.history, enabled: canManage });
  const [exporting, setExporting] = useState<string | null>(null);

  const change = useMutation({
    mutationFn: billingApi.changePlan,
    onSuccess: (data) => {
      queryClient.setQueryData(["billing", "overview"], data);
      notify.success(t("planChanged", { plan: t(`plans.${data.plan.code}.name`) }));
    },
    onError: (e) => notify.error(e),
  });

  const choose = async (plan: Plan) => {
    const ok = await confirmAction({
      title: t("confirmChange.title", { plan: t(`plans.${plan.code}.name`) }),
      description: t("confirmChange.body", { price: formatMinor(plan.monthlyPriceMinor, plan.currency) }),
      confirmLabel: t("confirmChange.action"),
    });
    if (ok) change.mutate(plan.code);
  };

  const exportStatement = async (month: string) => {
    setExporting(month);
    try {
      await billingApi.exportStatement(month);
    } catch (e) {
      notify.error(e);
    } finally {
      setExporting(null);
    }
  };

  if (!canManage) {
    return (
      <div>
        <PageHeader title={t("title")} />
        <Card><Empty icon={<Lock className="h-8 w-8" aria-hidden />} title={t("restricted.title")} hint={t("restricted.hint")} /></Card>
      </div>
    );
  }

  const o = overview.data;
  return (
    <div className="space-y-6">
      <PageHeader title={t("title")} subtitle={t("subtitle")} actions={<Link href="/settings/billing/invoices"><Button variant="secondary"><Receipt className="h-4 w-4" aria-hidden /> {ti("link")}</Button></Link>} />
      {overview.isError && <ErrorNote message={errorMessage(overview.error)} />}

      <div className="grid gap-6 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader icon={<Receipt className="h-4 w-4" aria-hidden />} title={t("usage.title")}
            subtitle={o ? t("usage.period", { from: formatDate(o.periodStart), to: formatDate(new Date(new Date(o.periodEnd).getTime() - 1).toISOString()), zone: o.timeZone }) : undefined} />
          <CardBody className="space-y-5">
            {!o ? <Skeleton className="h-32" /> : METRICS.map(({ metric, usage, limit }) => {
              const used = o.usage[usage];
              const max = limit(o.plan);
              const pct = max ? Math.min(100, (used * 100) / max) : 0;
              const over = max !== null && used > max;
              return (
                <div key={metric}>
                  <div className="flex items-baseline justify-between gap-3 text-sm">
                    <span className="font-medium">{t(`metrics.${metric}`)}</span>
                    <span className="ltr-nums text-muted">
                      {max === null ? t("usage.unlimited", { used: formatNumber(used) }) : t("usage.ofLimit", { used: formatNumber(used), limit: formatNumber(max) })}
                    </span>
                  </div>
                  {max !== null && (
                    <div className="mt-2 h-2 overflow-hidden rounded-full bg-surface-2" role="progressbar" aria-valuemin={0} aria-valuemax={max} aria-valuenow={used}
                      aria-label={t(`metrics.${metric}`)}>
                      <div className={cn("h-full rounded-full", over ? "bg-warning" : pct >= 80 ? "bg-brass-400" : "bg-jade-500")} style={{ width: `${pct}%` }} />
                    </div>
                  )}
                  <p className="mt-1 text-[11px] text-muted">{t(`metricHints.${metric}`)}{over && metric === "PAYMENTS" ? ` ${t("usage.overage")}` : ""}</p>
                </div>
              );
            })}
          </CardBody>
        </Card>

        <Card>
          <CardHeader title={t("estimate.title")} subtitle={o ? t(`plans.${o.plan.code}.name`) : undefined} />
          <CardBody>
            {!o ? <Skeleton className="h-32" /> : <StatementTable statement={o.estimate} />}
            <p className="mt-3 text-[11px] text-muted">{t("estimate.note")}</p>
          </CardBody>
        </Card>
      </div>

      <section aria-labelledby="plans-heading">
        <h2 id="plans-heading" className="mb-3 font-display text-base font-semibold">{t("plansTitle")}</h2>
        <div className="grid gap-4 md:grid-cols-3">
          {(plans.data ?? []).map((plan) => {
            const current = o?.plan.code === plan.code;
            return (
              <Card key={plan.code} className={cn("flex flex-col", current && "ring-2 ring-jade-500/60")}>
                <CardBody className="flex flex-1 flex-col gap-4 pt-5">
                  <div className="flex items-center justify-between">
                    <h3 className="font-display text-lg font-semibold">{t(`plans.${plan.code}.name`)}</h3>
                    {current && <Badge tone="green" dot>{t("current")}</Badge>}
                  </div>
                  <p className="text-sm text-muted">{t(`plans.${plan.code}.tagline`)}</p>
                  <p>
                    <span className="font-display text-2xl font-semibold ltr-nums">{formatMinor(plan.monthlyPriceMinor, plan.currency)}</span>
                    <span className="text-xs text-muted"> {t("perMonth")}</span>
                  </p>
                  <ul className="space-y-1.5 text-sm">
                    {[
                      plan.includedPayments === null ? t("features.unlimitedPayments") : t("features.payments", { count: formatNumber(plan.includedPayments) }),
                      plan.overagePer1000Minor > 0 ? t("features.overage", { price: formatMinor(plan.overagePer1000Minor, plan.currency) }) : null,
                      plan.seatLimit === null ? t("features.unlimitedSeats") : t("features.seats", { count: plan.seatLimit }),
                      plan.aiTokenLimit === null ? t("features.unlimitedAi") : t("features.ai", { count: formatNumber(plan.aiTokenLimit, true) }),
                    ].filter(Boolean).map((f) => (
                      <li key={f} className="flex gap-2"><Check className="mt-0.5 h-4 w-4 shrink-0 text-jade-400" aria-hidden />{f}</li>
                    ))}
                  </ul>
                  <div className="mt-auto">
                    <Button className="w-full" variant={current ? "secondary" : "primary"} disabled={current || change.isPending}
                      onClick={() => choose(plan)} loading={change.isPending && change.variables === plan.code}>
                      {current ? t("current") : t("choose")}
                    </Button>
                  </div>
                </CardBody>
              </Card>
            );
          })}
        </div>
        <p className="mt-3 text-xs text-muted">{t("vatNote")}</p>
      </section>

      <Card>
        <CardHeader title={t("history.title")} subtitle={t("history.subtitle")}
          actions={o && (
            <Button size="sm" variant="secondary" loading={exporting === o.period} onClick={() => exportStatement(o.period)}>
              <Download className="h-3.5 w-3.5" aria-hidden />{t("history.exportCurrent")}
            </Button>
          )} />
        <CardBody>
          {history.data && history.data.length === 0 && <p className="py-6 text-center text-sm text-muted">{t("history.empty")}</p>}
          {history.data && history.data.length > 0 && (
            <table className="w-full text-sm">
              <caption className="sr-only">{t("history.title")}</caption>
              <thead className="text-xs text-muted">
                <tr className="border-b border-border">
                  <th scope="col" className="py-2 text-start font-medium">{t("history.period")}</th>
                  <th scope="col" className="py-2 text-start font-medium">{t("history.plan")}</th>
                  <th scope="col" className="py-2 text-end font-medium">{t("metrics.PAYMENTS")}</th>
                  <th scope="col" className="py-2 text-end font-medium">{t("history.total")}</th>
                  <th scope="col" className="py-2"><span className="sr-only">{t("history.export")}</span></th>
                </tr>
              </thead>
              <tbody>
                {history.data.map((s) => (
                  <tr key={s.period} className="border-b border-border/60">
                    <td className="py-2 ltr-nums">{s.period}</td>
                    <td className="py-2">{t(`plans.${s.planCode}.name`)}</td>
                    <td className="py-2 text-end ltr-nums">{formatNumber(s.usage.payments)}</td>
                    <td className="py-2 text-end ltr-nums">{formatMinor(s.totalMinor, s.currency)}</td>
                    <td className="py-2 text-end">
                      <Button size="sm" variant="ghost" loading={exporting === s.period} onClick={() => exportStatement(s.period)}
                        aria-label={t("history.exportMonth", { month: s.period })}>
                        <Download className="h-3.5 w-3.5" aria-hidden />
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </CardBody>
      </Card>
    </div>
  );
}

function StatementTable({ statement }: { statement: Statement }) {
  const t = useTranslations("billing");
  const money = (minor: number) => formatMinor(minor, statement.currency);
  return (
    <table className="w-full text-sm">
      <caption className="sr-only">{t("estimate.title")}</caption>
      <tbody>
        {statement.lines.map((l) => (
          <tr key={l.code}>
            <th scope="row" className="py-1 text-start font-normal text-muted">
              {t(`lines.${l.code}`)}{l.quantity > 1 && <span className="ltr-nums"> × {formatNumber(l.quantity)}</span>}
            </th>
            <td className="py-1 text-end ltr-nums">{money(l.amountMinor)}</td>
          </tr>
        ))}
        <tr className="border-t border-border">
          <th scope="row" className="pt-2 text-start font-normal text-muted">{t("lines.SUBTOTAL")}</th>
          <td className="pt-2 text-end ltr-nums">{money(statement.subtotalMinor)}</td>
        </tr>
        <tr>
          <th scope="row" className="py-1 text-start font-normal text-muted">{t("lines.VAT")}</th>
          <td className="py-1 text-end ltr-nums">{money(statement.vatMinor)}</td>
        </tr>
        <tr className="border-t border-border font-semibold">
          <th scope="row" className="pt-2 text-start">{t("lines.TOTAL")}</th>
          <td className="pt-2 text-end ltr-nums" data-testid="billing-total">{money(statement.totalMinor)}</td>
        </tr>
      </tbody>
    </table>
  );
}
