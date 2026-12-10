"use client";

import { useState } from "react";
import Link from "next/link";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { BankFilesCard } from "@/components/payouts/bank-files";
import { Plus, Upload, UserPlus } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { payoutsApi, type PayoutSettings, type Beneficiary, type PayoutBatch, type PayoutBatchStatus, type PayoutPreview } from "@/lib/api/phase5";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatMoney, formatNumber } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, ErrorNote, Input, PageHeader, Segmented, Select } from "@/components/ui/primitives";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { confirmAction } from "@/components/ui/confirm";
import { CasePagination } from "@/components/refunds/refund-ui";
import { DataTable, EnumBadge, Field, Kpi, useEnumLabel } from "@/components/phase5/ui";

const STATUSES: (PayoutBatchStatus | "ALL")[] = ["ALL", "PENDING_APPROVAL", "DRAFT", "PROCESSING", "COMPLETED", "PARTIALLY_FAILED", "FAILED", "REJECTED", "CANCELLED"];

function totals(map: Record<string, number>) {
  return Object.entries(map ?? {}).map(([c, v]) => formatMoney(v, c)).join(" · ") || "—";
}

export default function PayoutsPage() {
  const t = useTranslations("payouts");
  const [view, setView] = useState<"batches" | "beneficiaries" | "bank" | "settings">("batches");
  const canApprove = usePermission("PAYOUT_APPROVE");
  const kpis = useQuery({ queryKey: ["payouts", "kpis"], queryFn: payoutsApi.kpis });
  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      {kpis.data && (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {(["pendingApproval", "processing", "failedItemsLast30Days", "beneficiariesInReview"] as const).map((k) => (
            <Kpi key={k} label={t(`kpi.${k}`)} value={formatNumber(Number(kpis.data[k] ?? 0))} />
          ))}
        </div>
      )}
      <Segmented value={view} onChange={setView} options={[{ value: "batches", label: t("tabs.batches") }, { value: "beneficiaries", label: t("tabs.beneficiaries") }, { value: "bank" as const, label: t("tabs.bank") }, ...(canApprove ? [{ value: "settings" as const, label: t("tabs.settings") }] : [])]} />
      {view === "batches" ? <Batches /> : view === "beneficiaries" ? <Beneficiaries /> : view === "bank" ? <BankFilesCard /> : <PayoutSettingsCard />}
    </div>
  );
}

function Batches() {
  const t = useTranslations("payouts");
  const label = useEnumLabel("payouts");
  const canRequest = usePermission("PAYOUT_REQUEST");
  const [status, setStatus] = useState<PayoutBatchStatus | "ALL">("ALL");
  const [page, setPage] = useState(0);
  const batches = useQuery({
    queryKey: ["payouts", "batches", status, page],
    queryFn: () => payoutsApi.batches({ status: status === "ALL" ? undefined : status, page, size: 25 }),
    placeholderData: keepPreviousData,
  });
  return (
    <Card className="overflow-hidden">
      <CardHeader
        title={t("batches.title")}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <Select aria-label={t("batches.filter")} value={status} onChange={(e) => { setStatus(e.target.value as PayoutBatchStatus | "ALL"); setPage(0); }}>
              {STATUSES.map((s) => <option key={s} value={s}>{s === "ALL" ? t("all") : label(s)}</option>)}
            </Select>
            {canRequest && <NewPayoutDialog />}
            {canRequest && <CsvDialog />}
          </div>
        }
      />
      <ErrorNote message={batches.isError ? errorMessage(batches.error) : null} />
      <DataTable<PayoutBatch>
        caption={t("batches.title")}
        loading={batches.isPending}
        rows={batches.data?.items}
        rowKey={(b) => b.id}
        emptyTitle={t("batches.empty")}
        emptyHint={t("batches.emptyHint")}
        columns={[
          { key: "ref", header: t("batches.reference"), cell: (b) => <Link className="font-medium text-jade-400 hover:underline" href={`/payouts/${b.id}`} dir="ltr">{b.reference}</Link> },
          { key: "name", header: t("batches.name"), cell: (b) => b.name ?? "—" },
          { key: "items", header: t("batches.items"), end: true, cell: (b) => formatNumber(b.itemCount) },
          { key: "total", header: t("batches.total"), end: true, cell: (b) => <span className="ltr-nums">{totals(b.totals)}</span> },
          { key: "status", header: t("batches.status"), cell: (b) => <EnumBadge ns="payouts" value={b.status} /> },
          { key: "by", header: t("batches.createdBy"), cell: (b) => b.createdByEmail ?? "—" },
          { key: "at", header: t("batches.createdAt"), cell: (b) => formatDateTime(b.createdAt) },
        ]}
      />
      {batches.data && <CasePagination page={batches.data.page} totalPages={batches.data.totalPages} totalItems={batches.data.totalItems} size={batches.data.size} fetching={batches.isFetching} onPage={setPage} />}
    </Card>
  );
}

function NewPayoutDialog() {
  const t = useTranslations("payouts");
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [beneficiaryId, setBeneficiaryId] = useState("");
  const [amount, setAmount] = useState("");
  const [reference, setReference] = useState("");
  const list = useQuery({ queryKey: ["payouts", "beneficiaries", "all"], queryFn: () => payoutsApi.beneficiaries({ size: 100 }), enabled: open });
  const create = useMutation({
    mutationFn: () => payoutsApi.create(undefined, [{ beneficiaryId: Number(beneficiaryId), amount, reference: reference || undefined }], true),
    onSuccess: (b) => { notify.success(t("single.created", { reference: b.reference })); qc.invalidateQueries({ queryKey: ["payouts"] }); setOpen(false); setAmount(""); setReference(""); },
    onError: (e) => notify.error(e),
  });
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button size="sm" onClick={() => setOpen(true)}><Plus className="h-4 w-4" aria-hidden /> {t("single.open")}</Button>
      <DialogContent title={t("single.title")} description={t("single.description")}>
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
          <Field label={t("single.beneficiary")} htmlFor="po-ben">
            <Select id="po-ben" required value={beneficiaryId} onChange={(e) => setBeneficiaryId(e.target.value)}>
              <option value="">{t("single.choose")}</option>
              {list.data?.items.filter((b) => b.active && !b.blocksPayout).map((b) => <option key={b.id} value={b.id}>{b.name} · {b.iban}</option>)}
            </Select>
          </Field>
          <Field label={t("single.amount")} htmlFor="po-amt"><Input id="po-amt" required inputMode="decimal" pattern="[0-9]+(\.[0-9]{1,2})?" value={amount} onChange={(e) => setAmount(e.target.value)} dir="ltr" /></Field>
          <Field label={t("single.reference")} htmlFor="po-ref"><Input id="po-ref" maxLength={140} value={reference} onChange={(e) => setReference(e.target.value)} /></Field>
          <div className="flex justify-end"><Button type="submit" loading={create.isPending}>{t("single.submit")}</Button></div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function CsvDialog() {
  const t = useTranslations("payouts");
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [file, setFile] = useState<File | null>(null);
  const [name, setName] = useState("");
  const [preview, setPreview] = useState<PayoutPreview | null>(null);
  const check = useMutation({ mutationFn: (f: File) => payoutsApi.previewCsv(f), onSuccess: setPreview, onError: (e) => notify.error(e) });
  const create = useMutation({
    mutationFn: () => payoutsApi.createCsv(file!, name || undefined, true),
    onSuccess: (b) => { notify.success(t("csv.created", { reference: b.reference })); qc.invalidateQueries({ queryKey: ["payouts"] }); setOpen(false); setPreview(null); setFile(null); },
    onError: (e) => notify.error(e),
  });
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button size="sm" variant="secondary" onClick={() => setOpen(true)}><Upload className="h-4 w-4" aria-hidden /> {t("csv.open")}</Button>
      <DialogContent title={t("csv.title")} description={t("csv.description")}>
        <div className="space-y-4">
          <Field label={t("csv.name")} htmlFor="csv-name"><Input id="csv-name" maxLength={140} value={name} onChange={(e) => setName(e.target.value)} /></Field>
          <Field label={t("csv.file")} htmlFor="csv-file" hint={t("csv.hint")}>
            <Input id="csv-file" type="file" accept=".csv,text/csv" onChange={(e) => { const f = e.target.files?.[0] ?? null; setFile(f); setPreview(null); if (f) check.mutate(f); }} />
          </Field>
          {check.isPending && <p className="text-sm text-muted">{t("csv.checking")}</p>}
          {preview && (
            <div className="space-y-2 text-sm">
              <p>{t("csv.summary", { valid: preview.validRows, total: preview.rows.length + preview.errors.length })} · <span className="ltr-nums">{totals(preview.totals)}</span></p>
              {preview.errors.length > 0 && (
                <ul className="max-h-40 list-disc overflow-auto ps-5 text-danger">
                  {preview.errors.slice(0, 50).map((er, i) => <li key={i}>{t("csv.line", { line: er.line })}: {er.message}</li>)}
                </ul>
              )}
            </div>
          )}
          <div className="flex justify-end"><Button disabled={!preview?.valid} loading={create.isPending} onClick={() => create.mutate()}>{t("csv.submit")}</Button></div>
        </div>
      </DialogContent>
    </Dialog>
  );
}

function Beneficiaries() {
  const t = useTranslations("payouts");
  const qc = useQueryClient();
  const canRequest = usePermission("PAYOUT_REQUEST");
  const canReview = usePermission("SCREENING_REVIEW");
  const [q, setQ] = useState("");
  const [page, setPage] = useState(0);
  const list = useQuery({ queryKey: ["payouts", "beneficiaries", q, page], queryFn: () => payoutsApi.beneficiaries({ q: q || undefined, page, size: 25 }), placeholderData: keepPreviousData });
  const refresh = () => qc.invalidateQueries({ queryKey: ["payouts", "beneficiaries"] });
  const act = useMutation({
    mutationFn: async ({ b, action }: { b: Beneficiary; action: "archive" | "rescreen" | "CLEAR" | "BLOCK" }) => {
      if (action === "archive") return payoutsApi.archiveBeneficiary(b.id);
      if (action === "rescreen") return payoutsApi.rescreen(b.id);
      return payoutsApi.reviewBeneficiary(b.id, action, t(`beneficiaries.reviewNote.${action}`));
    },
    onSuccess: () => { notify.success(t("beneficiaries.saved")); refresh(); },
    onError: (e) => notify.error(e),
  });
  return (
    <Card className="overflow-hidden">
      <CardHeader
        title={t("tabs.beneficiaries")}
        actions={<div className="flex gap-2"><Input aria-label={t("beneficiaries.search")} placeholder={t("beneficiaries.search")} value={q} onChange={(e) => { setQ(e.target.value); setPage(0); }} className="w-56" />{canRequest && <NewBeneficiaryDialog onDone={refresh} />}</div>}
      />
      <DataTable<Beneficiary>
        caption={t("tabs.beneficiaries")}
        loading={list.isPending}
        rows={list.data?.items}
        rowKey={(b) => b.id}
        emptyTitle={t("beneficiaries.empty")}
        columns={[
          { key: "name", header: t("beneficiaries.name"), cell: (b) => <><span className="font-medium">{b.name}</span>{b.bankName && <span className="block text-xs text-muted">{b.bankName}</span>}</> },
          { key: "iban", header: "IBAN", cell: (b) => <span className="font-mono text-xs" dir="ltr">{b.iban}</span> },
          { key: "cur", header: t("beneficiaries.currency"), cell: (b) => `${b.country} · ${b.currency}` },
          { key: "scr", header: t("beneficiaries.screening"), cell: (b) => <EnumBadge ns="payouts" value={b.screeningStatus} /> },
          { key: "act", header: "", end: true, cell: (b) => (
            <div className="flex justify-end gap-1">
              {canReview && b.screeningStatus === "PENDING_REVIEW" && <>
                <Button size="sm" variant="secondary" onClick={() => act.mutate({ b, action: "CLEAR" })}>{t("beneficiaries.clear")}</Button>
                <Button size="sm" variant="danger" onClick={() => act.mutate({ b, action: "BLOCK" })}>{t("beneficiaries.block")}</Button>
              </>}
              {canRequest && <Button size="sm" variant="ghost" onClick={() => act.mutate({ b, action: "rescreen" })}>{t("beneficiaries.rescreen")}</Button>}
              {canRequest && b.active && <Button size="sm" variant="ghost" onClick={async () => { if (await confirmAction({ title: t("beneficiaries.archiveTitle", { name: b.name }), tone: "danger" })) act.mutate({ b, action: "archive" }); }}>{t("beneficiaries.archive")}</Button>}
            </div>
          ) },
        ]}
      />
      {list.data && <CasePagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} size={list.data.size} fetching={list.isFetching} onPage={setPage} />}
    </Card>
  );
}

function NewBeneficiaryDialog({ onDone }: { onDone: () => void }) {
  const t = useTranslations("payouts");
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState({ name: "", iban: "", email: "", reference: "" });
  const [ibanNote, setIbanNote] = useState<string | null>(null);
  const create = useMutation({
    mutationFn: () => payoutsApi.createBeneficiary({ name: form.name, iban: form.iban, email: form.email || undefined, reference: form.reference || undefined }),
    onSuccess: () => { notify.success(t("beneficiaries.created")); onDone(); setOpen(false); setForm({ name: "", iban: "", email: "", reference: "" }); },
    onError: (e) => notify.error(e),
  });
  const checkIban = async () => {
    if (!form.iban) return;
    try {
      const r = await payoutsApi.validateIban(form.iban);
      setIbanNote(r.valid ? `✓ ${r.bankName ?? r.country ?? ""}` : (r.errorMessage ?? t("beneficiaries.ibanInvalid")));
    } catch (e) { setIbanNote(errorMessage(e)); }
  };
  const set = (k: keyof typeof form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [k]: e.target.value });
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button size="sm" onClick={() => setOpen(true)}><UserPlus className="h-4 w-4" aria-hidden /> {t("beneficiaries.add")}</Button>
      <DialogContent title={t("beneficiaries.add")} description={t("beneficiaries.addHint")}>
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
          <Field label={t("beneficiaries.name")} htmlFor="b-name"><Input id="b-name" required maxLength={200} value={form.name} onChange={set("name")} /></Field>
          <Field label="IBAN" htmlFor="b-iban" hint={ibanNote ?? undefined}><Input id="b-iban" required maxLength={50} dir="ltr" value={form.iban} onChange={set("iban")} onBlur={checkIban} /></Field>
          <Field label={t("beneficiaries.email")} htmlFor="b-email"><Input id="b-email" type="email" value={form.email} onChange={set("email")} /></Field>
          <Field label={t("beneficiaries.reference")} htmlFor="b-ref"><Input id="b-ref" maxLength={100} value={form.reference} onChange={set("reference")} /></Field>
          <div className="flex justify-end"><Button type="submit" loading={create.isPending}>{t("beneficiaries.save")}</Button></div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function PayoutSettingsCard() {
  const settings = useQuery({ queryKey: ["payouts", "settings"], queryFn: payoutsApi.settings });
  if (settings.isError) return <ErrorNote message={errorMessage(settings.error)} />;
  return settings.data ? <PayoutSettingsForm key={JSON.stringify(settings.data)} current={settings.data} /> : null;
}

function PayoutSettingsForm({ current }: { current: PayoutSettings }) {
  const t = useTranslations("payouts.settings");
  const qc = useQueryClient();
  const [f, setF] = useState({
    debtorName: current.debtorName ?? "", debtorIban: current.debtorIban ?? "", debtorBic: current.debtorBic ?? "",
    thresholds: Object.entries(current.approvalThresholds ?? {}).map(([c, v]) => `${c}:${v}`).join(", "),
  });
  const save = useMutation({
    mutationFn: () => payoutsApi.saveSettings({
      debtorName: f.debtorName, debtorIban: f.debtorIban, debtorBic: f.debtorBic,
      approvalThresholds: Object.fromEntries(f.thresholds.split(",").map((x) => x.trim()).filter(Boolean).map((x) => { const [c, v] = x.split(":"); return [c.trim().toUpperCase(), Number(v)]; })),
    }),
    onSuccess: () => { notify.success(t("saved")); qc.invalidateQueries({ queryKey: ["payouts", "settings"] }); },
    onError: (e) => notify.error(e),
  });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Card>
      <CardHeader title={t("title")} subtitle={t("subtitle", { max: current.maxBatchItems })} />
      <CardBody>
        <form className="grid gap-4 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
          <Field label={t("debtorName")} htmlFor="ps-n"><Input id="ps-n" maxLength={140} value={f.debtorName} onChange={set("debtorName")} /></Field>
          <Field label={t("debtorIban")} htmlFor="ps-i"><Input id="ps-i" dir="ltr" maxLength={50} value={f.debtorIban} onChange={set("debtorIban")} /></Field>
          <Field label={t("debtorBic")} htmlFor="ps-b"><Input id="ps-b" dir="ltr" maxLength={11} value={f.debtorBic} onChange={set("debtorBic")} /></Field>
          <Field label={t("thresholds")} htmlFor="ps-t" hint={t("thresholdsHint")}><Input id="ps-t" dir="ltr" value={f.thresholds} onChange={set("thresholds")} /></Field>
          <div className="flex justify-end sm:col-span-2"><Button type="submit" loading={save.isPending}>{t("save")}</Button></div>
        </form>
      </CardBody>
    </Card>
  );
}
