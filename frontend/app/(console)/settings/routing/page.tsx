"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ArrowDown, ArrowUp, Pencil, Plus, Trash2 } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { routingApi, type RoutingRule, type RoutingRuleInput, type RoutingSimulation } from "@/lib/api/phase5";
import { notify } from "@/lib/toast";
import { formatDateTime } from "@/lib/utils";
import { Badge, Button, Card, CardBody, CardHeader, ErrorNote, Input, PageHeader, Select } from "@/components/ui/primitives";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { confirmAction } from "@/components/ui/confirm";
import { DataTable, Field, useEnumLabel } from "@/components/phase5/ui";
import { RoutingResult } from "@/components/phase5/routing-result";

const STRATEGIES = ["PRIORITY", "LOWEST_COST", "HIGHEST_SUCCESS_RATE", "WEIGHTED"];
const csv = (v: string) => v.split(",").map((x) => x.trim().toUpperCase()).filter(Boolean);

export default function RoutingPage() {
  const t = useTranslations("routing");
  const label = useEnumLabel("routing");
  const qc = useQueryClient();
  const rules = useQuery({ queryKey: ["routing", "rules"], queryFn: routingApi.rules });
  const [editing, setEditing] = useState<RoutingRule | "new" | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ["routing"] });
  const reorder = useMutation({ mutationFn: routingApi.reorder, onSuccess: refresh, onError: (e) => notify.error(e) });
  const remove = useMutation({ mutationFn: routingApi.remove, onSuccess: refresh, onError: (e) => notify.error(e) });
  const move = (i: number, d: -1 | 1) => {
    const ids = rules.data!.filter((r) => !r.defaultRule).map((r) => r.id);
    const j = i + d;
    if (j < 0 || j >= ids.length) return;
    [ids[i], ids[j]] = [ids[j], ids[i]];
    reorder.mutate(ids);
  };
  const ordered = rules.data?.filter((r) => !r.defaultRule) ?? [];
  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} actions={<Button onClick={() => setEditing("new")}><Plus className="h-4 w-4" aria-hidden /> {t("add")}</Button>} />
      <ErrorNote message={rules.isError ? errorMessage(rules.error) : null} />
      <Card className="overflow-hidden">
        <CardHeader title={t("rules")} subtitle={t("rulesHint")} />
        <DataTable<RoutingRule>
          caption={t("rules")}
          loading={rules.isPending}
          rows={rules.data}
          rowKey={(r) => r.id}
          emptyTitle={t("empty")}
          columns={[
            { key: "p", header: "#", cell: (r) => (r.defaultRule ? "∞" : r.priority) },
            { key: "n", header: t("name"), cell: (r) => <>{r.name} {r.defaultRule && <Badge tone="ink">{t("default")}</Badge>} {!r.enabled && <Badge>{t("disabled")}</Badge>}</> },
            { key: "c", header: t("conditions"), cell: (r) => <span className="text-xs text-muted">{describe(r, t)}</span> },
            { key: "s", header: t("strategy"), cell: (r) => label(r.strategy) },
            { key: "t", header: t("targets"), cell: (r) => <span dir="ltr" className="font-mono text-xs">{r.targets.map((x) => (r.strategy === "WEIGHTED" ? `${x.providerCode}:${x.weight}` : x.providerCode)).join(" → ")}</span> },
            { key: "u", header: t("updated"), cell: (r) => <span className="text-xs text-muted">{r.updatedBy ?? ""} {r.updatedAt ? formatDateTime(r.updatedAt) : ""}</span> },
            { key: "x", header: "", end: true, cell: (r) => (
              <div className="flex justify-end gap-1">
                {!r.defaultRule && <>
                  <Button size="icon" variant="ghost" aria-label={t("up")} onClick={() => move(ordered.indexOf(r), -1)}><ArrowUp className="h-4 w-4" aria-hidden /></Button>
                  <Button size="icon" variant="ghost" aria-label={t("down")} onClick={() => move(ordered.indexOf(r), 1)}><ArrowDown className="h-4 w-4" aria-hidden /></Button>
                </>}
                <Button size="icon" variant="ghost" aria-label={t("edit")} onClick={() => setEditing(r)}><Pencil className="h-4 w-4" aria-hidden /></Button>
                {!r.defaultRule && <Button size="icon" variant="ghost" aria-label={t("delete")} onClick={async () => { if (await confirmAction({ title: t("deleteTitle", { name: r.name }), tone: "danger" })) remove.mutate(r.id); }}><Trash2 className="h-4 w-4" aria-hidden /></Button>}
              </div>
            ) },
          ]}
        />
      </Card>
      <Simulator />
      {editing && <RuleDialog rule={editing === "new" ? null : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); refresh(); }} />}
    </div>
  );
}

function describe(r: RoutingRule, t: ReturnType<typeof useTranslations>) {
  const c = r.conditions ?? {};
  const parts = [
    c.currencies?.length ? c.currencies.join("/") : null,
    c.methods?.length ? c.methods.join("/") : null,
    c.countries?.length ? c.countries.join("/") : null,
    c.minAmount != null ? `≥ ${c.minAmount}` : null,
    c.maxAmount != null ? `≤ ${c.maxAmount}` : null,
    c.customerPrefix ? `${c.customerPrefix}*` : null,
  ].filter(Boolean);
  return parts.length ? parts.join(" · ") : t("anyPayment");
}

function RuleDialog({ rule, onClose, onSaved }: { rule: RoutingRule | null; onClose: () => void; onSaved: () => void }) {
  const t = useTranslations("routing");
  const label = useEnumLabel("routing");
  const c = rule?.conditions ?? {};
  const [f, setF] = useState({
    name: rule?.name ?? "", enabled: rule?.enabled ?? true, strategy: rule?.strategy ?? "PRIORITY",
    currencies: (c.currencies ?? []).join(","), methods: (c.methods ?? []).join(","), countries: (c.countries ?? []).join(","),
    minAmount: c.minAmount?.toString() ?? "", maxAmount: c.maxAmount?.toString() ?? "", customerPrefix: c.customerPrefix ?? "",
    targets: (rule?.targets ?? []).map((x) => `${x.providerCode}:${x.weight}`).join(", "),
  });
  const save = useMutation({
    mutationFn: () => {
      const body: RoutingRuleInput = {
        name: f.name, enabled: f.enabled, defaultRule: rule?.defaultRule, strategy: f.strategy, version: rule?.version,
        conditions: { currencies: csv(f.currencies), methods: csv(f.methods), countries: csv(f.countries), minAmount: f.minAmount ? Number(f.minAmount) : null, maxAmount: f.maxAmount ? Number(f.maxAmount) : null, customerPrefix: f.customerPrefix || null },
        targets: f.targets.split(",").map((x) => x.trim()).filter(Boolean).map((x) => { const [code, w] = x.split(":"); return { providerCode: code.trim(), weight: w ? Number(w) : 0 }; }),
      };
      return rule ? routingApi.update(rule.id, body) : routingApi.create(body);
    },
    onSuccess: () => { notify.success(t("saved")); onSaved(); },
    onError: (e) => notify.error(e),
  });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent title={rule ? t("editTitle") : t("add")} description={t("dialogHint")}>
        <form className="grid gap-3 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
          <Field label={t("name")} htmlFor="r-n"><Input id="r-n" required maxLength={120} value={f.name} onChange={set("name")} /></Field>
          <Field label={t("strategy")} htmlFor="r-s"><Select id="r-s" value={f.strategy} onChange={set("strategy")}>{STRATEGIES.map((s) => <option key={s} value={s}>{label(s)}</option>)}</Select></Field>
          {!rule?.defaultRule && <>
            <Field label={t("currencies")} htmlFor="r-c" hint="SAR, AED"><Input id="r-c" dir="ltr" value={f.currencies} onChange={set("currencies")} /></Field>
            <Field label={t("methods")} htmlFor="r-m" hint="CARD, BANK_TRANSFER"><Input id="r-m" dir="ltr" value={f.methods} onChange={set("methods")} /></Field>
            <Field label={t("countries")} htmlFor="r-co" hint="SA, AE"><Input id="r-co" dir="ltr" value={f.countries} onChange={set("countries")} /></Field>
            <Field label={t("customerPrefix")} htmlFor="r-p"><Input id="r-p" dir="ltr" value={f.customerPrefix} onChange={set("customerPrefix")} /></Field>
            <Field label={t("minAmount")} htmlFor="r-min"><Input id="r-min" type="number" value={f.minAmount} onChange={set("minAmount")} /></Field>
            <Field label={t("maxAmount")} htmlFor="r-max"><Input id="r-max" type="number" value={f.maxAmount} onChange={set("maxAmount")} /></Field>
          </>}
          <div className="sm:col-span-2"><Field label={t("targets")} htmlFor="r-t" hint={t("targetsHint")}><Input id="r-t" required dir="ltr" value={f.targets} onChange={set("targets")} /></Field></div>
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={f.enabled} onChange={(e) => setF({ ...f, enabled: e.target.checked })} /> {t("enabled")}</label>
          <div className="flex justify-end sm:col-span-2"><Button type="submit" loading={save.isPending}>{t("save")}</Button></div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function Simulator() {
  const t = useTranslations("routing");
  const [f, setF] = useState({ amount: "1000", currency: "SAR", method: "CARD", country: "SA", customerRef: "" });
  const [result, setResult] = useState<RoutingSimulation | null>(null);
  const run = useMutation({
    mutationFn: () => routingApi.simulate({ amount: Number(f.amount), currency: f.currency, method: f.method, country: f.country || undefined, customerRef: f.customerRef || undefined }),
    onSuccess: setResult, onError: (e) => notify.error(e),
  });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Card>
      <CardHeader title={t("simulate")} subtitle={t("simulateHint")} />
      <CardBody className="space-y-4">
        <form className="grid gap-3 sm:grid-cols-6 sm:items-end" onSubmit={(e) => { e.preventDefault(); run.mutate(); }}>
          <Field label={t("amount")} htmlFor="s-a"><Input id="s-a" type="number" required value={f.amount} onChange={set("amount")} /></Field>
          <Field label={t("currency")} htmlFor="s-c"><Input id="s-c" dir="ltr" maxLength={3} value={f.currency} onChange={set("currency")} /></Field>
          <Field label={t("method")} htmlFor="s-m"><Input id="s-m" dir="ltr" value={f.method} onChange={set("method")} /></Field>
          <Field label={t("country")} htmlFor="s-co"><Input id="s-co" dir="ltr" maxLength={2} value={f.country} onChange={set("country")} /></Field>
          <Field label={t("customer")} htmlFor="s-cu"><Input id="s-cu" dir="ltr" value={f.customerRef} onChange={set("customerRef")} /></Field>
          <Button type="submit" loading={run.isPending}>{t("run")}</Button>
        </form>
        {result && <RoutingResult result={result} />}
      </CardBody>
    </Card>
  );
}
