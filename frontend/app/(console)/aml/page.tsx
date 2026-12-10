"use client";

import { useState } from "react";
import Link from "next/link";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { GoAmlSettingsCard } from "@/components/aml/goaml";
import { errorMessage } from "@/lib/api/client";
import { amlApi, type AmlCaseStatus, type AmlCaseSummary, type AmlRule } from "@/lib/api/phase5";
import { notify } from "@/lib/toast";
import { formatDateTime, formatNumber } from "@/lib/utils";
import { Badge, Button, Card, CardHeader, ErrorNote, Input, PageHeader, Segmented, Select } from "@/components/ui/primitives";
import { CasePagination } from "@/components/refunds/refund-ui";
import { DataTable, EnumBadge, Kpi, useEnumLabel } from "@/components/phase5/ui";

const STATUSES: (AmlCaseStatus | "ALL")[] = ["ALL", "OPEN", "INVESTIGATING", "ESCALATED", "REPORTED", "CLOSED_FALSE_POSITIVE"];

export default function AmlPage() {
  const t = useTranslations("aml");
  const [tab, setTab] = useState<"cases" | "rules" | "goaml">("cases");
  const kpis = useQuery({ queryKey: ["aml", "kpis"], queryFn: amlApi.kpis });
  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      {kpis.data && (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {(["open", "investigating", "escalated", "overdue"] as const).map((k) => <Kpi key={k} label={t(`kpi.${k}`)} value={formatNumber(kpis.data[k] ?? 0)} />)}
        </div>
      )}
      <Segmented value={tab} onChange={setTab} options={[{ value: "cases", label: t("tabs.cases") }, { value: "rules", label: t("tabs.rules") }, { value: "goaml", label: t("tabs.goaml") }]} />
      {tab === "cases" ? <Cases /> : tab === "rules" ? <Rules /> : <GoAmlSettingsCard />}
    </div>
  );
}

function Cases() {
  const t = useTranslations("aml");
  const label = useEnumLabel("aml");
  const [status, setStatus] = useState<AmlCaseStatus | "ALL">("OPEN");
  const [overdue, setOverdue] = useState(false);
  const [mine, setMine] = useState(false);
  const [page, setPage] = useState(0);
  const cases = useQuery({
    queryKey: ["aml", "cases", status, overdue, mine, page],
    queryFn: () => amlApi.cases({ status: status === "ALL" ? undefined : status, overdue, assignedToMe: mine, page, size: 25 }),
    placeholderData: keepPreviousData,
  });
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("tabs.cases")} actions={
        <div className="flex flex-wrap items-center gap-3 text-sm">
          <Select aria-label={t("cases.filter")} value={status} onChange={(e) => { setStatus(e.target.value as AmlCaseStatus | "ALL"); setPage(0); }}>
            {STATUSES.map((s) => <option key={s} value={s}>{s === "ALL" ? t("all") : label(s)}</option>)}
          </Select>
          <label className="flex items-center gap-1.5"><input type="checkbox" checked={overdue} onChange={(e) => setOverdue(e.target.checked)} /> {t("cases.overdueOnly")}</label>
          <label className="flex items-center gap-1.5"><input type="checkbox" checked={mine} onChange={(e) => setMine(e.target.checked)} /> {t("cases.mine")}</label>
        </div>
      } />
      <ErrorNote message={cases.isError ? errorMessage(cases.error) : null} />
      <DataTable<AmlCaseSummary>
        caption={t("tabs.cases")}
        loading={cases.isPending}
        rows={cases.data?.items}
        rowKey={(c) => c.amlCase.id}
        emptyTitle={t("cases.empty")}
        columns={[
          { key: "r", header: t("cases.reference"), cell: (c) => <Link href={`/aml/${c.amlCase.id}`} className="font-medium text-jade-400 hover:underline" dir="ltr">{c.amlCase.reference}</Link> },
          { key: "c", header: t("cases.customer"), cell: (c) => <span dir="ltr">{c.amlCase.customerRef}</span> },
          { key: "s", header: t("cases.status"), cell: (c) => <EnumBadge ns="aml" value={c.amlCase.status} /> },
          { key: "v", header: t("cases.severity"), cell: (c) => <EnumBadge ns="aml" value={c.amlCase.severity} /> },
          { key: "ru", header: t("cases.rules"), cell: (c) => <span className="text-xs">{c.rules.map(label).join(", ")}</span> },
          { key: "a", header: t("cases.alerts"), end: true, cell: (c) => c.alertCount },
          { key: "as", header: t("cases.assignee"), cell: (c) => c.amlCase.assigneeEmail ?? "—" },
          { key: "d", header: t("cases.due"), cell: (c) => <>{c.amlCase.slaDueAt ? formatDateTime(c.amlCase.slaDueAt) : "—"}{c.overdue && <Badge tone="red" className="ms-2">{t("cases.overdue")}</Badge>}</> },
        ]}
      />
      {cases.data && <CasePagination page={cases.data.page} totalPages={cases.data.totalPages} totalItems={cases.data.totalItems} size={cases.data.size} fetching={cases.isFetching} onPage={setPage} />}
    </Card>
  );
}

function Rules() {
  const t = useTranslations("aml");
  const label = useEnumLabel("aml");
  const qc = useQueryClient();
  const rules = useQuery({ queryKey: ["aml", "rules"], queryFn: amlApi.rules });
  const save = useMutation({
    mutationFn: (r: AmlRule) => amlApi.updateRule(r.type, r),
    onSuccess: () => { notify.success(t("rules.saved")); qc.invalidateQueries({ queryKey: ["aml", "rules"] }); },
    onError: (e) => notify.error(e),
  });
  const reset = useMutation({ mutationFn: (type: string) => amlApi.resetRule(type), onSuccess: () => qc.invalidateQueries({ queryKey: ["aml", "rules"] }), onError: (e) => notify.error(e) });
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("tabs.rules")} subtitle={rules.data ? t("rules.source", { source: rules.data.jurisdictionSource }) : undefined} />
      <ErrorNote message={rules.isError ? errorMessage(rules.error) : null} />
      <div className="divide-y divide-border">
        {rules.data?.rules.map((r) => <RuleRow key={r.type + (r.updatedBy ?? "")} rule={r} label={label(r.type)} onSave={(x) => save.mutate(x)} onReset={() => reset.mutate(r.type)} />)}
      </div>
    </Card>
  );
}

function RuleRow({ rule, label, onSave, onReset }: { rule: AmlRule; label: string; onSave: (r: AmlRule) => void; onReset: () => void }) {
  const t = useTranslations("aml");
  const [r, setR] = useState(rule);
  const has = (p: string) => rule.params.includes(p);
  const num = (v: string) => (v === "" ? null : Number(v));
  return (
    <div className="flex flex-wrap items-end gap-3 px-5 py-4 text-sm">
      <label className="flex min-w-[14rem] items-center gap-2 font-medium"><input type="checkbox" checked={r.enabled} onChange={(e) => setR({ ...r, enabled: e.target.checked })} /> {label} <EnumBadge ns="aml" value={r.severity} /></label>
      {has("AMOUNT") && <label className="space-y-1"><span className="block text-xs text-muted">{t("rules.amount")}</span><Input type="number" className="w-32" value={r.amountThreshold ?? ""} onChange={(e) => setR({ ...r, amountThreshold: num(e.target.value) })} /></label>}
      {has("WINDOW") && <label className="space-y-1"><span className="block text-xs text-muted">{t("rules.window")}</span><Input type="number" className="w-24" value={r.windowHours ?? ""} onChange={(e) => setR({ ...r, windowHours: num(e.target.value) })} /></label>}
      {has("COUNT") && <label className="space-y-1"><span className="block text-xs text-muted">{t("rules.count")}</span><Input type="number" className="w-24" value={r.countThreshold ?? ""} onChange={(e) => setR({ ...r, countThreshold: num(e.target.value) })} /></label>}
      {has("DAYS") && <label className="space-y-1"><span className="block text-xs text-muted">{t("rules.dormant")}</span><Input type="number" className="w-24" value={r.dormantDays ?? ""} onChange={(e) => setR({ ...r, dormantDays: num(e.target.value) })} /></label>}
      {has("COUNTRIES") && <label className="space-y-1"><span className="block text-xs text-muted">{t("rules.countries")}</span><Input className="w-56" value={(r.countries ?? []).join(",")} onChange={(e) => setR({ ...r, countries: e.target.value.split(",").map((c) => c.trim().toUpperCase()).filter(Boolean) })} /></label>}
      <div className="ms-auto flex gap-2">
        {rule.custom && <Button size="sm" variant="ghost" onClick={onReset}>{t("rules.reset")}</Button>}
        <Button size="sm" onClick={() => onSave(r)}>{t("rules.save")}</Button>
      </div>
    </div>
  );
}
