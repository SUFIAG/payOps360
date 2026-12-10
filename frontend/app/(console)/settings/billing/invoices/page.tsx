"use client";

import { useState } from "react";
import Link from "next/link";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { errorMessage } from "@/lib/api/client";
import { invoicesApi, type BillingProfile, type Invoice, type ZatcaEnvironment } from "@/lib/api/invoices";
import { notify } from "@/lib/toast";
import { formatDate, formatMinor } from "@/lib/utils";
import { Badge, Button, Card, CardHeader, ErrorNote, Input, PageHeader } from "@/components/ui/primitives";
import { DataTable, EnumBadge } from "@/components/phase5/ui";

export default function InvoicesPage() {
  const t = useTranslations("invoices");
  const list = useQuery({ queryKey: ["invoices", "mine"], queryFn: invoicesApi.list });
  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      <Card className="overflow-hidden">
        <CardHeader title={t("title")} />
        <ErrorNote message={list.isError ? errorMessage(list.error) : null} />
        <InvoiceTable rows={list.data} loading={list.isPending} />
      </Card>
      <ProfileCard />
      <OperatorPanel />
    </div>
  );
}

function InvoiceTable({ rows, loading, actions }: { rows?: Invoice[]; loading: boolean; actions?: (i: Invoice) => React.ReactNode }) {
  const t = useTranslations("invoices");
  const today = new Date().toISOString().slice(0, 10);
  return (
    <DataTable<Invoice>
      caption={t("title")}
      loading={loading}
      rows={rows}
      rowKey={(i) => i.id}
      emptyTitle={t("empty")}
      emptyHint={t("emptyHint")}
      columns={[
        { key: "n", header: t("col.number"), cell: (i) => <Link href={`/settings/billing/invoices/${i.id}`} className="font-medium text-jade-400 hover:underline" dir="ltr">{i.number}</Link> },
        { key: "k", header: t("col.kind"), cell: (i) => <EnumBadge ns="invoices" value={i.kind} /> },
        ...(actions ? [{ key: "o", header: t("operator.tenant"), cell: (i: Invoice) => i.buyer.name }] : []),
        { key: "p", header: t("col.period"), cell: (i) => <span dir="ltr">{i.period}</span> },
        { key: "i", header: t("col.issued"), cell: (i) => formatDate(i.issuedAt) },
        { key: "d", header: t("col.due"), cell: (i) => <>{formatDate(i.dueDate)}{i.kind === "INVOICE" && i.status === "ISSUED" && i.dueDate < today && <Badge tone="red" className="ms-2">{t("overdue")}</Badge>}</> },
        { key: "t", header: t("col.total"), end: true, cell: (i) => <span className="ltr-nums">{formatMinor(i.totalMinor, i.currency)}</span> },
        { key: "s", header: t("col.status"), cell: (i) => <EnumBadge ns="invoices" value={i.status} /> },
        ...(actions ? [{ key: "a", header: "", end: true, cell: actions }] : []),
      ]}
    />
  );
}

const FIELDS: (keyof BillingProfile)[] = ["legalName", "vatNumber", "crNumber", "addressLine", "city", "postalCode", "country", "billingEmail"];

function ProfileCard() {
  const profile = useQuery({ queryKey: ["invoices", "profile"], queryFn: invoicesApi.profile });
  if (profile.isPending) return null;
  return <ProfileForm initial={profile.data ?? { legalName: "", country: "SA" }} />;
}

function ProfileForm({ initial }: { initial: BillingProfile }) {
  const t = useTranslations("invoices");
  const qc = useQueryClient();
  const [form, setForm] = useState<BillingProfile>(initial);
  const save = useMutation({
    mutationFn: () => invoicesApi.saveProfile(Object.fromEntries(Object.entries(form).map(([k, v]) => [k, v === "" ? undefined : v])) as BillingProfile),
    onSuccess: () => { notify.success(t("profile.saved")); qc.invalidateQueries({ queryKey: ["invoices", "profile"] }); },
    onError: (e) => notify.error(e),
  });
  return (
    <Card>
      <CardHeader title={t("profile.title")} subtitle={t("profile.help")} />
      <div className="grid gap-3 px-5 pb-5 text-sm sm:grid-cols-2 lg:grid-cols-4">
        {FIELDS.map((f) => (
          <label key={f} className="space-y-1"><span className="block text-xs text-muted">{t(`profile.${f}`)}</span>
            <Input value={form[f] ?? ""} onChange={(e) => setForm({ ...form, [f]: f === "country" ? e.target.value.toUpperCase() : e.target.value })} /></label>
        ))}
        <div className="flex items-end"><Button disabled={!form.legalName?.trim() || save.isPending} onClick={() => save.mutate()}>{t("profile.save")}</Button></div>
      </div>
    </Card>
  );
}

/** Shown only to the platform operator organisation (the API answers 409 to everyone else). */
function OperatorPanel() {
  const t = useTranslations("invoices");
  const qc = useQueryClient();
  const year = new Date().getFullYear();
  const revenue = useQuery({ queryKey: ["invoices", "revenue", year], queryFn: () => invoicesApi.revenue(year), retry: false });
  const all = useQuery({ queryKey: ["invoices", "all"], queryFn: () => invoicesApi.all(), retry: false, enabled: revenue.isSuccess });
  const done = (msg: string) => { notify.success(msg); qc.invalidateQueries({ queryKey: ["invoices"] }); };
  const paid = useMutation({ mutationFn: ({ id, ref }: { id: number; ref: string }) => invoicesApi.markPaid(id, ref), onSuccess: () => done(t("operator.paidOk")), onError: (e) => notify.error(e) });
  const voided = useMutation({ mutationFn: ({ id, reason }: { id: number; reason: string }) => invoicesApi.void(id, reason), onSuccess: () => done(t("operator.voided")), onError: (e) => notify.error(e) });
  if (!revenue.isSuccess) return null;
  const ask = (label: string) => { const v = window.prompt(label); return v && v.trim() ? v.trim() : null; };
  return (
    <>
      <ZatcaCard />
      <Card className="overflow-hidden">
        <CardHeader title={t("operator.revenue", { year })} />
        <DataTable
          caption={t("operator.revenue", { year })}
          rows={revenue.data}
          rowKey={(r) => r.month + r.currency}
          emptyTitle={t("empty")}
          columns={[
            { key: "m", header: t("operator.month"), cell: (r) => <span dir="ltr">{r.month}</span> },
            { key: "i", header: t("operator.invoiced"), end: true, cell: (r) => formatMinor(r.invoicedMinor, r.currency) },
            { key: "v", header: t("operator.vat"), end: true, cell: (r) => formatMinor(r.vatMinor, r.currency) },
            { key: "c", header: t("operator.credited"), end: true, cell: (r) => formatMinor(r.creditedMinor, r.currency) },
            { key: "p", header: t("operator.paid"), end: true, cell: (r) => formatMinor(r.paidMinor, r.currency) },
            { key: "o", header: t("operator.outstanding"), end: true, cell: (r) => formatMinor(r.outstandingMinor, r.currency) },
          ]}
        />
      </Card>
      <Card className="overflow-hidden">
        <CardHeader title={t("operator.title")} />
        <InvoiceTable rows={all.data} loading={all.isPending} actions={(i) => i.kind !== "INVOICE" || i.status === "VOIDED" ? null : (
          <div className="flex justify-end gap-1">
            {i.status === "ISSUED" && <Button size="sm" variant="ghost" onClick={() => { const ref = ask(t("operator.paymentReference")); if (ref) paid.mutate({ id: i.id, ref }); }}>{t("operator.markPaid")}</Button>}
            <Button size="sm" variant="ghost" onClick={() => { const reason = ask(t("operator.voidReason")); if (reason) voided.mutate({ id: i.id, reason }); }}>{t("operator.void")}</Button>
          </div>
        )} />
      </Card>
    </>
  );
}

function ZatcaCard() {
  const t = useTranslations("invoices.zatca");
  const qc = useQueryClient();
  const status = useQuery({ queryKey: ["invoices", "zatca-status"], queryFn: invoicesApi.zatcaStatus, retry: false });
  const [env, setEnv] = useState<ZatcaEnvironment>("SANDBOX");
  const [otp, setOtp] = useState("");
  const onboard = useMutation({
    mutationFn: () => invoicesApi.zatcaOnboard(env, otp),
    onSuccess: () => { notify.success(t("onboarded")); setOtp(""); void qc.invalidateQueries({ queryKey: ["invoices"] }); },
    onError: (e) => notify.error(e),
  });
  const resubmit = useMutation({ mutationFn: invoicesApi.zatcaResubmit, onSuccess: () => void qc.invalidateQueries({ queryKey: ["invoices"] }), onError: (e) => notify.error(e) });
  if (!status.data) return null;
  const s = status.data;
  return (
    <Card className="space-y-3 p-4">
      <CardHeader title={t("title")} subtitle={s.onboarded ? t("active", { env: s.environment ?? "", icv: s.icv }) : t("notOnboarded")} />
      {s.detail && <ErrorNote message={s.detail} />}
      <div className="flex flex-wrap gap-2 text-xs">
        {Object.entries(s.documents).map(([k, v]) => <Badge key={k} tone={k === "REJECTED" ? "red" : k === "PENDING" ? "amber" : "green"}>{k}: {v}</Badge>)}
      </div>
      <div className="flex flex-wrap items-end gap-2">
        <select className="rounded border border-border bg-transparent px-2 py-1.5 text-sm" value={env} aria-label={t("environment")} onChange={(e) => setEnv(e.target.value as ZatcaEnvironment)}>
          {(["SANDBOX", "SIMULATION", "PRODUCTION"] as const).map((e) => <option key={e} value={e}>{e}</option>)}
        </select>
        <Input value={otp} onChange={(e) => setOtp(e.target.value)} placeholder={t("otp")} aria-label={t("otp")} inputMode="numeric" maxLength={6} className="w-32" />
        <Button size="sm" loading={onboard.isPending} disabled={otp.length !== 6} onClick={() => onboard.mutate()}>{s.onboarded ? t("renew") : t("onboard")}</Button>
      </div>
      <p className="text-xs text-muted">{t("hint")}</p>
      {s.rejected.length > 0 && (
        <ul className="space-y-1 text-xs">
          {s.rejected.map((d) => (
            <li key={d.invoiceId} className="flex items-start justify-between gap-2 border-t border-border pt-1">
              <span dir="ltr">#{d.invoiceId} (ICV {d.icv}): {d.errors.join("; ")}</span>
              <Button size="sm" variant="ghost" onClick={() => resubmit.mutate(d.invoiceId)}>{t("resubmit")}</Button>
            </li>
          ))}
        </ul>
      )}
    </Card>
  );
}
