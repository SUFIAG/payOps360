"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Plus, Receipt, Trash2 } from "lucide-react";
import { providersApi, reconciliationApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatPercent } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Select, Skeleton } from "@/components/ui/primitives";
import { useEnumLabel } from "@/components/ui/enum-label";
import type { FeeRule, FeeSchedule, PaymentMethod } from "@/types/api";

const METHODS: PaymentMethod[] = ["CARD", "DIGITAL_WALLET", "BANK_TRANSFER", "REAL_TIME_PAYMENT", "CASH_PICKUP", "BNPL"];

interface RuleRow { key: number; method: string; currency: string; percentage: string; fixedFee: string }

let nextKey = 1;
const toRow = (r: FeeRule): RuleRow => ({
  key: nextKey++, method: r.method ?? "", currency: r.currency ?? "", percentage: String(r.percentage), fixedFee: String(r.fixedFee ?? 0),
});

/** Per-provider expected fee schedule (percentage + fixed, optionally per method / currency). */
export function FeeScheduleTab() {
  const t = useTranslations("reconciliation.fees");
  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list });
  const [provider, setProvider] = useState("");
  const selected = provider || providers.data?.[0]?.code || "";
  const schedule = useQuery({
    queryKey: ["recon", "fee-schedule", selected],
    queryFn: () => reconciliationApi.feeSchedule(selected),
    enabled: !!selected,
  });

  return (
    <Card>
      <CardHeader
        title={t("title")}
        subtitle={t("subtitle")}
        icon={<Receipt className="h-4 w-4" aria-hidden />}
        actions={
          <Select aria-label={t("provider")} value={selected} onChange={(e) => setProvider(e.target.value)}>
            {providers.data?.map((p) => <option key={p.code} value={p.code}>{p.name}</option>)}
          </Select>
        }
      />
      <CardBody>
        <ErrorNote message={schedule.isError ? errorMessage(schedule.error) : null} />
        {schedule.isPending ? (
          <div className="space-y-2">{Array.from({ length: 3 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}</div>
        ) : schedule.data ? (
          <ScheduleEditor key={schedule.data.providerCode} schedule={schedule.data} />
        ) : null}
      </CardBody>
    </Card>
  );
}

function ScheduleEditor({ schedule }: { schedule: FeeSchedule }) {
  const t = useTranslations("reconciliation.fees");
  const label = useEnumLabel();
  const qc = useQueryClient();
  const canManage = usePermission("RECON_MANAGE");
  const [rows, setRows] = useState<RuleRow[]>(() => schedule.rules.map(toRow));
  const [invalid, setInvalid] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: (rules: FeeRule[]) => reconciliationApi.saveFeeSchedule(schedule.providerCode, rules),
    onSuccess: (data) => {
      qc.setQueryData(["recon", "fee-schedule", schedule.providerCode], data);
      notify.success(t("saved"));
    },
    onError: (e) => notify.error(e),
  });

  const update = (key: number, patch: Partial<RuleRow>) => setRows((rs) => rs.map((r) => (r.key === key ? { ...r, ...patch } : r)));

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    const rules: FeeRule[] = [];
    for (const r of rows) {
      const percentage = Number(r.percentage);
      const fixedFee = Number(r.fixedFee || 0);
      if (!Number.isFinite(percentage) || percentage < 0 || percentage > 100) return setInvalid(t("invalid.percentage"));
      if (!Number.isFinite(fixedFee) || fixedFee < 0) return setInvalid(t("invalid.fixedFee"));
      if (r.currency && !/^[A-Za-z]{3}$/.test(r.currency)) return setInvalid(t("invalid.currency"));
      rules.push({ method: r.method || undefined, currency: r.currency ? r.currency.toUpperCase() : undefined, percentage, fixedFee });
    }
    const keys = rules.map((r) => `${r.method ?? ""}|${r.currency ?? ""}`);
    if (new Set(keys).size !== keys.length) return setInvalid(t("invalid.duplicate"));
    setInvalid(null);
    save.mutate(rules);
  };

  const th = "py-2 pe-3 font-medium";

  return (
    <form onSubmit={submit} className="space-y-4">
      <p className="text-xs text-muted">
        {t("formula")}
        {schedule.fallbackPercentage !== undefined && (
          <>
            {" "}
            {t("fallback", { percent: formatPercent(schedule.fallbackPercentage, 2) })}
          </>
        )}
      </p>
      {rows.length === 0 ? (
        <Empty icon={<Receipt className="h-6 w-6" aria-hidden />} title={t("emptyTitle")} hint={t("emptyHint")} />
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full min-w-[560px] text-sm">
            <caption className="sr-only">{t("caption")}</caption>
            <thead>
              <tr className="border-b border-border text-start text-xs uppercase tracking-wider text-muted">
                <th scope="col" className={th}>{t("columns.method")}</th>
                <th scope="col" className={th}>{t("columns.currency")}</th>
                <th scope="col" className={th}>{t("columns.percentage")}</th>
                <th scope="col" className={th}>{t("columns.fixedFee")}</th>
                <th scope="col" className="py-2"><span className="sr-only">{t("columns.actions")}</span></th>
              </tr>
            </thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.key} className="border-b border-border/60">
                  <td className="py-2 pe-3">
                    <Select aria-label={t("columns.method")} className="w-full" value={r.method} disabled={!canManage} onChange={(e) => update(r.key, { method: e.target.value })}>
                      <option value="">{t("anyMethod")}</option>
                      {METHODS.map((m) => <option key={m} value={m}>{t.has(`methods.${m}`) ? t(`methods.${m}`) : label("method", m)}</option>)}
                    </Select>
                  </td>
                  <td className="py-2 pe-3">
                    <Input aria-label={t("columns.currency")} dir="ltr" value={r.currency} disabled={!canManage} maxLength={3} placeholder={t("anyCurrency")} className="w-24 uppercase"
                      onChange={(e) => update(r.key, { currency: e.target.value })} />
                  </td>
                  <td className="py-2 pe-3">
                    <Input aria-label={t("columns.percentage")} dir="ltr" type="number" min={0} max={100} step={0.0001} value={r.percentage} disabled={!canManage} className="w-28"
                      onChange={(e) => update(r.key, { percentage: e.target.value })} />
                  </td>
                  <td className="py-2 pe-3">
                    <Input aria-label={t("columns.fixedFee")} dir="ltr" type="number" min={0} step={0.01} value={r.fixedFee} disabled={!canManage} className="w-28"
                      onChange={(e) => update(r.key, { fixedFee: e.target.value })} />
                  </td>
                  <td className="py-2 text-end">
                    {canManage && (
                      <Button type="button" variant="ghost" size="icon" aria-label={t("removeRule")} onClick={() => setRows((rs) => rs.filter((x) => x.key !== r.key))}>
                        <Trash2 className="h-4 w-4" aria-hidden />
                      </Button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <ErrorNote message={invalid} />
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs text-muted">
          {schedule.updatedAt
            ? schedule.updatedBy
              ? t("lastChangedBy", { date: formatDateTime(schedule.updatedAt), user: schedule.updatedBy })
              : t("lastChanged", { date: formatDateTime(schedule.updatedAt) })
            : t("neverChanged")}
        </span>
        {canManage && (
          <div className="flex gap-2">
            <Button type="button" variant="secondary" onClick={() => setRows((rs) => [...rs, toRow({ percentage: 0, fixedFee: 0 })])}
              disabled={rows.length >= 50}>
              <Plus className="h-4 w-4" aria-hidden /> {t("addRule")}
            </Button>
            <Button type="submit" loading={save.isPending}>{t("save")}</Button>
          </div>
        )}
      </div>
      {!canManage && <p className="text-xs text-muted">{t("readOnly")}</p>}
    </form>
  );
}
