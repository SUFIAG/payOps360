"use client";

import { useState } from "react";
import Link from "next/link";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Plus, Trash2 } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { FRAUD_RULE_TYPES, fraudApi, type FraudCase, type FraudCaseStatus, type FraudListEntry, type FraudRule, type FraudRuleSet } from "@/lib/api/phase5";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatMoney } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, ErrorNote, Input, PageHeader, Segmented, Select } from "@/components/ui/primitives";
import { CasePagination } from "@/components/refunds/refund-ui";
import { DataTable, EnumBadge, Field, useEnumLabel } from "@/components/phase5/ui";

type Tab = "cases" | "rules" | "lists";

export default function FraudPage() {
  const t = useTranslations("fraud");
  const canManage = usePermission("FRAUD_MANAGE");
  const [tab, setTab] = useState<Tab>("cases");
  const tabs: { value: Tab; label: string }[] = [{ value: "cases", label: t("tabs.cases") }];
  if (canManage) tabs.push({ value: "rules", label: t("tabs.rules") }, { value: "lists", label: t("tabs.lists") });
  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      <Segmented value={tab} options={tabs} onChange={setTab} />
      {tab === "cases" && <Cases />}
      {tab === "rules" && canManage && <Rules />}
      {tab === "lists" && canManage && <Lists />}
    </div>
  );
}

function Cases() {
  const t = useTranslations("fraud");
  const label = useEnumLabel("fraud");
  const qc = useQueryClient();
  const [status, setStatus] = useState<FraudCaseStatus>("PENDING");
  const [page, setPage] = useState(0);
  const cases = useQuery({ queryKey: ["fraud", "cases", status, page], queryFn: () => fraudApi.cases({ status, page, size: 25 }), placeholderData: keepPreviousData });
  const review = useMutation({
    mutationFn: ({ c, d }: { c: FraudCase; d: "APPROVE" | "DECLINE" }) => fraudApi.review(c.id, d, t(`cases.note.${d}`)),
    onSuccess: () => { notify.success(t("cases.reviewed")); qc.invalidateQueries({ queryKey: ["fraud", "cases"] }); },
    onError: (e) => notify.error(e),
  });
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("tabs.cases")} actions={
        <Select aria-label={t("cases.filter")} value={status} onChange={(e) => { setStatus(e.target.value as FraudCaseStatus); setPage(0); }}>
          {(["PENDING", "APPROVED", "DECLINED", "BLOCKED", "SHADOW"] as const).map((s) => <option key={s} value={s}>{label(s)}</option>)}
        </Select>
      } />
      <ErrorNote message={cases.isError ? errorMessage(cases.error) : null} />
      <DataTable<FraudCase>
        caption={t("tabs.cases")}
        loading={cases.isPending}
        rows={cases.data?.items}
        rowKey={(c) => c.id}
        emptyTitle={t("cases.empty")}
        columns={[
          { key: "p", header: t("cases.payment"), cell: (c) => <Link href={`/payments/${c.paymentReference}`} className="font-mono text-xs text-jade-400 hover:underline" dir="ltr">{c.paymentReference}</Link> },
          { key: "a", header: t("cases.amount"), end: true, cell: (c) => <span className="ltr-nums">{formatMoney(c.amount, c.currency)}</span> },
          { key: "s", header: t("cases.score"), end: true, cell: (c) => c.score },
          { key: "d", header: t("cases.decision"), cell: (c) => <EnumBadge ns="fraud" value={c.decision} /> },
          { key: "r", header: t("cases.reasons"), cell: (c) => <span className="text-xs text-muted">{c.reasons.join("; ")}</span> },
          { key: "c", header: t("cases.customer"), cell: (c) => `${c.customerRef ?? "—"} ${c.country ? "· " + c.country : ""}` },
          { key: "t", header: t("cases.created"), cell: (c) => formatDateTime(c.createdAt) },
          { key: "x", header: "", end: true, cell: (c) => c.status === "PENDING" ? (
            <div className="flex justify-end gap-1">
              <Button size="sm" variant="secondary" onClick={() => review.mutate({ c, d: "APPROVE" })}>{t("cases.approve")}</Button>
              <Button size="sm" variant="danger" onClick={() => review.mutate({ c, d: "DECLINE" })}>{t("cases.decline")}</Button>
            </div>
          ) : <span className="text-xs text-muted">{c.reviewedBy ?? ""}</span> },
        ]}
      />
      {cases.data && <CasePagination page={cases.data.page} totalPages={cases.data.totalPages} totalItems={cases.data.totalItems} size={cases.data.size} fetching={cases.isFetching} onPage={setPage} />}
    </Card>
  );
}

function Rules() {
  const current = useQuery({ queryKey: ["fraud", "rules"], queryFn: fraudApi.rules });
  if (current.isError) return <ErrorNote message={errorMessage(current.error)} />;
  if (!current.data) return null;
  return <RulesEditor key={current.data.version} set={current.data} />;
}

function RulesEditor({ set: current }: { set: FraudRuleSet }) {
  const t = useTranslations("fraud");
  const label = useEnumLabel("fraud");
  const qc = useQueryClient();
  const [rules, setRules] = useState<FraudRule[]>(current.rules);
  const [reviewAt, setReviewAt] = useState(current.thresholds.reviewAt);
  const [blockAt, setBlockAt] = useState(current.thresholds.blockAt);
  const [note, setNote] = useState("");
  const [backtest, setBacktest] = useState<Record<string, unknown> | null>(null);
  const publish = useMutation({
    mutationFn: () => fraudApi.publish({ rules, reviewAt, blockAt, note: note || undefined }),
    onSuccess: (s) => { notify.success(t("rules.published", { version: s.version })); qc.invalidateQueries({ queryKey: ["fraud", "rules"] }); setNote(""); },
    onError: (e) => notify.error(e),
  });
  const test = useMutation({ mutationFn: () => fraudApi.backtest({ rules, reviewAt, blockAt }, 30), onSuccess: setBacktest, onError: (e) => notify.error(e) });
  const patch = (i: number, p: Partial<FraudRule>) => setRules(rules.map((r, j) => (j === i ? { ...r, ...p } : r)));
  const num = (v: string) => (v === "" ? null : Number(v));
  return (
    <Card>
      <CardHeader title={t("rules.title", { version: current.version })} subtitle={t("rules.subtitle")} />
      <CardBody className="space-y-4">
        <div className="grid gap-3 sm:grid-cols-3">
          <Field label={t("rules.reviewAt")} htmlFor="f-rev"><Input id="f-rev" type="number" min={1} value={reviewAt} onChange={(e) => setReviewAt(Number(e.target.value))} /></Field>
          <Field label={t("rules.blockAt")} htmlFor="f-blk"><Input id="f-blk" type="number" min={1} value={blockAt} onChange={(e) => setBlockAt(Number(e.target.value))} /></Field>
          <Field label={t("rules.note")} htmlFor="f-note"><Input id="f-note" maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[960px] text-sm">
            <caption className="sr-only">{t("tabs.rules")}</caption>
            <thead><tr className="text-xs uppercase text-muted">
              {["name", "type", "weight", "threshold", "window", "values", "mode", "enabled"].map((k) => <th key={k} className="px-2 py-2 text-start font-medium">{t(`rules.col.${k}`)}</th>)}<th />
            </tr></thead>
            <tbody>
              {rules.map((r, i) => (
                <tr key={i} className="border-t border-border/60">
                  <td className="px-2 py-1.5"><Input aria-label={t("rules.col.name")} value={r.name} onChange={(e) => patch(i, { name: e.target.value })} /></td>
                  <td className="px-2 py-1.5"><Select aria-label={t("rules.col.type")} value={r.type} onChange={(e) => patch(i, { type: e.target.value as FraudRule["type"] })}>{FRAUD_RULE_TYPES.map((x) => <option key={x} value={x}>{label(x)}</option>)}</Select></td>
                  <td className="px-2 py-1.5"><Input aria-label={t("rules.col.weight")} type="number" className="w-20" value={r.weight} onChange={(e) => patch(i, { weight: Number(e.target.value) })} /></td>
                  <td className="px-2 py-1.5"><Input aria-label={t("rules.col.threshold")} type="number" className="w-28" value={r.threshold ?? ""} onChange={(e) => patch(i, { threshold: num(e.target.value) })} /></td>
                  <td className="px-2 py-1.5"><Input aria-label={t("rules.col.window")} type="number" className="w-24" value={r.windowMinutes ?? ""} onChange={(e) => patch(i, { windowMinutes: num(e.target.value) })} /></td>
                  <td className="px-2 py-1.5"><Input aria-label={t("rules.col.values")} value={(r.values ?? []).join(",")} onChange={(e) => patch(i, { values: e.target.value.split(",").map((v) => v.trim()).filter(Boolean) })} /></td>
                  <td className="px-2 py-1.5"><Select aria-label={t("rules.col.mode")} value={r.mode} onChange={(e) => patch(i, { mode: e.target.value as FraudRule["mode"] })}><option value="ACTIVE">{label("ACTIVE")}</option><option value="SHADOW">{label("SHADOW")}</option></Select></td>
                  <td className="px-2 py-1.5"><input aria-label={t("rules.col.enabled")} type="checkbox" checked={r.enabled} onChange={(e) => patch(i, { enabled: e.target.checked })} /></td>
                  <td className="px-2 py-1.5"><Button size="icon" variant="ghost" aria-label={t("rules.remove")} onClick={() => setRules(rules.filter((_, j) => j !== i))}><Trash2 className="h-4 w-4" aria-hidden /></Button></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" onClick={() => setRules([...rules, { name: t("rules.newName"), type: "AMOUNT_ABOVE", weight: 30, enabled: true, mode: "SHADOW", threshold: 10000, values: [] }])}><Plus className="h-4 w-4" aria-hidden /> {t("rules.add")}</Button>
          <Button variant="outline" loading={test.isPending} onClick={() => test.mutate()}>{t("rules.backtest")}</Button>
          <Button loading={publish.isPending} onClick={() => publish.mutate()}>{t("rules.publish")}</Button>
        </div>
        {backtest && (
          <div className="rounded-lg border border-border p-3 text-sm">
            <p className="mb-1 font-medium">{t("rules.backtestResult")}</p>
            <dl className="grid gap-2 sm:grid-cols-4">
              {(["draft", "current"] as const).flatMap((side) => Object.entries((backtest[side] ?? {}) as Record<string, number>).map(([k, v]) => (
                <div key={side + k}><dt className="text-xs text-muted">{t(`rules.${side}`)} · {label(k.toUpperCase())}</dt><dd className="tabular-nums">{String(v)}</dd></div>
              )))}
              <div><dt className="text-xs text-muted">{t("rules.evaluated")}</dt><dd className="tabular-nums">{String(backtest.evaluated ?? 0)}</dd></div>
            </dl>
          </div>
        )}
      </CardBody>
    </Card>
  );
}

function Lists() {
  const t = useTranslations("fraud");
  const label = useEnumLabel("fraud");
  const qc = useQueryClient();
  const lists = useQuery({ queryKey: ["fraud", "lists"], queryFn: fraudApi.lists });
  const [form, setForm] = useState({ listType: "BLOCK", kind: "CUSTOMER", value: "", note: "" });
  const add = useMutation({
    mutationFn: () => fraudApi.addList({ ...form, note: form.note || undefined }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["fraud", "lists"] }); setForm({ ...form, value: "", note: "" }); },
    onError: (e) => notify.error(e),
  });
  const remove = useMutation({ mutationFn: (id: number) => fraudApi.removeList(id), onSuccess: () => qc.invalidateQueries({ queryKey: ["fraud", "lists"] }), onError: (e) => notify.error(e) });
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("tabs.lists")} subtitle={t("lists.subtitle")} />
      <CardBody>
        <form className="grid gap-3 sm:grid-cols-5 sm:items-end" onSubmit={(e) => { e.preventDefault(); add.mutate(); }}>
          <Field label={t("lists.list")} htmlFor="l-t"><Select id="l-t" value={form.listType} onChange={(e) => setForm({ ...form, listType: e.target.value })}><option value="BLOCK">{label("BLOCK")}</option><option value="ALLOW">{label("ALLOW")}</option></Select></Field>
          <Field label={t("lists.kind")} htmlFor="l-k"><Select id="l-k" value={form.kind} onChange={(e) => setForm({ ...form, kind: e.target.value })}>{["CUSTOMER", "COUNTRY", "BIN", "EMAIL_DOMAIN"].map((k) => <option key={k} value={k}>{label(k)}</option>)}</Select></Field>
          <Field label={t("lists.value")} htmlFor="l-v"><Input id="l-v" required maxLength={140} value={form.value} onChange={(e) => setForm({ ...form, value: e.target.value })} /></Field>
          <Field label={t("lists.note")} htmlFor="l-n"><Input id="l-n" maxLength={500} value={form.note} onChange={(e) => setForm({ ...form, note: e.target.value })} /></Field>
          <Button type="submit" loading={add.isPending}>{t("lists.add")}</Button>
        </form>
      </CardBody>
      <DataTable<FraudListEntry>
        caption={t("tabs.lists")}
        loading={lists.isPending}
        rows={lists.data}
        rowKey={(e) => e.id}
        emptyTitle={t("lists.empty")}
        columns={[
          { key: "l", header: t("lists.list"), cell: (e) => <EnumBadge ns="fraud" value={e.listType} /> },
          { key: "k", header: t("lists.kind"), cell: (e) => label(e.kind) },
          { key: "v", header: t("lists.value"), cell: (e) => <span className="font-mono text-xs" dir="ltr">{e.value}</span> },
          { key: "n", header: t("lists.note"), cell: (e) => e.note ?? "—" },
          { key: "b", header: t("lists.addedBy"), cell: (e) => `${e.createdBy ?? ""} · ${formatDateTime(e.createdAt)}` },
          { key: "x", header: "", end: true, cell: (e) => <Button size="icon" variant="ghost" aria-label={t("lists.remove")} onClick={() => remove.mutate(e.id)}><Trash2 className="h-4 w-4" aria-hidden /></Button> },
        ]}
      />
    </Card>
  );
}
