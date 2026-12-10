"use client";

import { useState } from "react";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { errorMessage } from "@/lib/api/client";
import { ledgerApi, type AccountType, type EntryKind, type LedgerEntry, type LineInput, type TrialBalanceRow } from "@/lib/api/ledger";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime } from "@/lib/utils";
import { Badge, Button, Card, CardHeader, ErrorNote, Input, PageHeader, Segmented, Select } from "@/components/ui/primitives";
import { CasePagination } from "@/components/refunds/refund-ui";
import { DataTable, EnumBadge, useEnumLabel } from "@/components/phase5/ui";

const KINDS: EntryKind[] = ["PAYMENT_CAPTURE", "PAYMENT_SETTLE", "REFUND", "CHARGEBACK", "PAYOUT", "MANUAL", "REVERSAL"];
const TYPES: AccountType[] = ["ASSET", "LIABILITY", "EQUITY", "INCOME", "EXPENSE"];
type Tab = "trial" | "journal" | "accounts" | "close";

const amount = (v: number) => (v ? Number(v).toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 4 }) : "—");

export default function LedgerPage() {
  const t = useTranslations("ledger");
  const [tab, setTab] = useState<Tab>("trial");
  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      <Segmented value={tab} onChange={setTab} options={(["trial", "journal", "accounts", "close"] as const).map((v) => ({ value: v, label: t(`tabs.${v}`) }))} />
      {tab === "trial" && <TrialBalanceCard />}
      {tab === "journal" && <Journal />}
      {tab === "accounts" && <Accounts />}
      {tab === "close" && <PeriodClose />}
    </div>
  );
}

function TrialBalanceCard() {
  const t = useTranslations("ledger");
  const [currency, setCurrency] = useState("");
  const [asOf, setAsOf] = useState("");
  const tb = useQuery({
    queryKey: ["ledger", "tb", currency, asOf],
    queryFn: () => ledgerApi.trialBalance({ currency: currency || undefined, asOf: asOf ? new Date(`${asOf}T23:59:59Z`).toISOString() : undefined }),
    placeholderData: keepPreviousData,
  });
  const currencies = Object.keys(tb.data?.totals ?? {});
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("tabs.trial")} actions={
        <div className="flex flex-wrap items-center gap-3 text-sm">
          {tb.data && <Badge tone={tb.data.balanced ? "green" : "red"} dot>{tb.data.balanced ? t("balanced") : t("unbalanced")}</Badge>}
          <label className="flex items-center gap-1.5">{t("asOf")} <Input type="date" className="w-40" value={asOf} onChange={(e) => setAsOf(e.target.value)} /></label>
          <Input aria-label={t("currency")} placeholder={t("allCurrencies")} className="w-32" maxLength={3} value={currency} onChange={(e) => setCurrency(e.target.value.toUpperCase())} />
        </div>
      } />
      <ErrorNote message={tb.isError ? errorMessage(tb.error) : null} />
      <DataTable<TrialBalanceRow>
        caption={t("tabs.trial")}
        loading={tb.isPending}
        rows={tb.data?.rows}
        rowKey={(r) => `${r.accountCode}-${r.currency}`}
        emptyTitle={t("empty")}
        emptyHint={t("emptyHint")}
        columns={[
          { key: "a", header: t("account"), cell: (r) => <span><span dir="ltr" className="font-mono text-xs text-muted">{r.accountCode}</span> {r.accountName}</span> },
          { key: "t", header: t("type"), cell: (r) => <EnumBadge ns="ledger" value={r.type} /> },
          { key: "c", header: t("currency"), cell: (r) => r.currency },
          { key: "d", header: t("debit"), end: true, cell: (r) => <span className="tabular-nums">{amount(r.debit)}</span> },
          { key: "cr", header: t("credit"), end: true, cell: (r) => <span className="tabular-nums">{amount(r.credit)}</span> },
          { key: "b", header: t("balance"), end: true, cell: (r) => <span className={`tabular-nums font-medium ${r.balance < 0 ? "text-danger" : ""}`}>{amount(r.balance)}</span> },
        ]}
      />
      {currencies.length > 0 && (
        <div className="border-t border-border px-5 py-3 text-sm">
          {currencies.map((c) => (
            <p key={c} className="flex justify-between tabular-nums"><span className="font-medium">{t("total")} {c}</span>
              <span>{t("debit")} {amount(tb.data!.totals[c].debit)} · {t("credit")} {amount(tb.data!.totals[c].credit)}</span></p>
          ))}
        </div>
      )}
    </Card>
  );
}

function Journal() {
  const t = useTranslations("ledger");
  const label = useEnumLabel("ledger");
  const canManage = usePermission("LEDGER_MANAGE");
  const qc = useQueryClient();
  const [kind, setKind] = useState<EntryKind | "">("");
  const [sourceRef, setSourceRef] = useState("");
  const [page, setPage] = useState(0);
  const entries = useQuery({
    queryKey: ["ledger", "entries", kind, sourceRef, page],
    queryFn: () => ledgerApi.entries({ kind: kind || undefined, sourceRef: sourceRef || undefined, page, size: 25 }),
    placeholderData: keepPreviousData,
  });
  const reverse = useMutation({
    mutationFn: ({ id, reason }: { id: number; reason: string }) => ledgerApi.reverse(id, reason),
    onSuccess: () => { notify.success(t("journal.reversed")); qc.invalidateQueries({ queryKey: ["ledger"] }); },
    onError: (e) => notify.error(e),
  });
  const ask = (e: LedgerEntry) => {
    const reason = window.prompt(t("journal.reason"));
    if (reason && reason.trim()) reverse.mutate({ id: e.id, reason: reason.trim() });
  };
  return (
    <div className="space-y-5">
      {canManage && <ManualEntry />}
      <Card className="overflow-hidden">
        <CardHeader title={t("tabs.journal")} actions={
          <div className="flex flex-wrap items-center gap-3 text-sm">
            <Select aria-label={t("journal.filterKind")} value={kind} onChange={(e) => { setKind(e.target.value as EntryKind | ""); setPage(0); }}>
              <option value="">{t("journal.allKinds")}</option>
              {KINDS.map((k) => <option key={k} value={k}>{label(k)}</option>)}
            </Select>
            <Input aria-label={t("journal.source")} placeholder={t("journal.source")} className="w-48" value={sourceRef} onChange={(e) => { setSourceRef(e.target.value); setPage(0); }} />
          </div>
        } />
        <ErrorNote message={entries.isError ? errorMessage(entries.error) : null} />
        <DataTable<LedgerEntry>
          caption={t("tabs.journal")}
          loading={entries.isPending}
          rows={entries.data?.items}
          rowKey={(e) => e.id}
          emptyTitle={t("empty")}
          emptyHint={t("emptyHint")}
          columns={[
            { key: "id", header: "#", cell: (e) => <span dir="ltr" className="font-mono text-xs">{e.id}</span> },
            { key: "d", header: t("journal.date"), cell: (e) => formatDateTime(e.effectiveAt) },
            { key: "k", header: t("type"), cell: (e) => <EnumBadge ns="ledger" value={e.kind} /> },
            { key: "s", header: t("journal.description"), cell: (e) => (
              <div className="space-y-0.5">
                <p>{e.description}</p>
                {e.sourceRef && <p dir="ltr" className="font-mono text-xs text-muted">{e.sourceRef}</p>}
                {e.reversedByEntryId && <Badge tone="amber">{t("journal.reversedBy", { id: e.reversedByEntryId })}</Badge>}
                {e.reversesEntryId && <Badge tone="gray">{t("journal.reverses", { id: e.reversesEntryId })}</Badge>}
              </div>
            ) },
            { key: "l", header: t("journal.lines"), cell: (e) => (
              <table className="text-xs tabular-nums"><tbody>
                {e.lines.map((l, i) => (
                  <tr key={i}><td className="pe-3"><span dir="ltr" className="font-mono">{l.accountCode}</span> {l.accountName}</td>
                    <td className="pe-3 text-end">{l.debit ? `${t("debit")} ${amount(l.debit)}` : ""}</td>
                    <td className="pe-3 text-end">{l.credit ? `${t("credit")} ${amount(l.credit)}` : ""}</td>
                    <td>{l.currency}</td></tr>
                ))}
              </tbody></table>
            ) },
            { key: "p", header: t("journal.postedBy"), cell: (e) => <span className="text-xs">{e.postedByEmail}</span> },
            { key: "x", header: "", end: true, cell: (e) => canManage && e.kind !== "REVERSAL" && !e.reversedByEntryId
              ? <Button size="sm" variant="ghost" disabled={reverse.isPending} onClick={() => ask(e)}>{t("journal.reverse")}</Button> : null },
          ]}
        />
        {entries.data && <CasePagination page={entries.data.page} totalPages={entries.data.totalPages} totalItems={entries.data.totalItems} size={entries.data.size} fetching={entries.isFetching} onPage={setPage} />}
      </Card>
    </div>
  );
}

const blankLine = (): LineInput => ({ account: "", currency: "SAR", debit: "", credit: "" });

function ManualEntry() {
  const t = useTranslations("ledger");
  const qc = useQueryClient();
  const accounts = useQuery({ queryKey: ["ledger", "accounts"], queryFn: ledgerApi.accounts });
  const [description, setDescription] = useState("");
  const [date, setDate] = useState("");
  const [lines, setLines] = useState<LineInput[]>([blankLine(), blankLine()]);
  const diff: Record<string, number> = {};
  lines.forEach((l) => { diff[l.currency] = (diff[l.currency] ?? 0) + Number(l.debit || 0) - Number(l.credit || 0); });
  const off = Object.entries(diff).filter(([, v]) => Math.abs(v) > 0.00001);
  const post = useMutation({
    mutationFn: () => ledgerApi.post({
      description, effectiveAt: date ? new Date(`${date}T12:00:00Z`).toISOString() : undefined,
      lines: lines.map((l) => ({ account: l.account, currency: l.currency, debit: l.debit || undefined, credit: l.credit || undefined })),
    }),
    onSuccess: () => { notify.success(t("journal.posted")); setDescription(""); setLines([blankLine(), blankLine()]); qc.invalidateQueries({ queryKey: ["ledger"] }); },
    onError: (e) => notify.error(e),
  });
  const set = (i: number, patch: Partial<LineInput>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)));
  return (
    <Card>
      <CardHeader title={t("journal.new")} />
      <div className="space-y-3 px-5 pb-5 text-sm">
        <div className="flex flex-wrap gap-3">
          <Input aria-label={t("journal.description")} placeholder={t("journal.description")} className="min-w-[18rem] flex-1" maxLength={300} value={description} onChange={(e) => setDescription(e.target.value)} />
          <label className="flex items-center gap-1.5">{t("journal.effectiveAt")} <Input type="date" className="w-40" value={date} onChange={(e) => setDate(e.target.value)} /></label>
        </div>
        {lines.map((l, i) => (
          <div key={i} className="flex flex-wrap items-center gap-2">
            <Select aria-label={t("account")} value={l.account} onChange={(e) => set(i, { account: e.target.value })}>
              <option value="">{t("account")}</option>
              {accounts.data?.filter((a) => a.active).map((a) => <option key={a.code} value={a.code}>{a.code} {a.name}</option>)}
            </Select>
            <Input aria-label={t("currency")} className="w-20" maxLength={3} value={l.currency} onChange={(e) => set(i, { currency: e.target.value.toUpperCase() })} />
            <Input aria-label={t("debit")} placeholder={t("debit")} type="number" min="0" step="0.01" className="w-32" value={l.debit} onChange={(e) => set(i, { debit: e.target.value, credit: e.target.value ? "" : l.credit })} />
            <Input aria-label={t("credit")} placeholder={t("credit")} type="number" min="0" step="0.01" className="w-32" value={l.credit} onChange={(e) => set(i, { credit: e.target.value, debit: e.target.value ? "" : l.debit })} />
            {lines.length > 2 && <Button size="sm" variant="ghost" onClick={() => setLines(lines.filter((_, j) => j !== i))}>{t("journal.removeLine")}</Button>}
          </div>
        ))}
        <div className="flex flex-wrap items-center gap-3">
          <Button size="sm" variant="secondary" onClick={() => setLines([...lines, blankLine()])}>{t("journal.addLine")}</Button>
          {off.map(([c, v]) => <Badge key={c} tone="red">{t("journal.difference", { amount: `${amount(Math.abs(v))} ${c}` })}</Badge>)}
          <Button className="ms-auto" disabled={post.isPending || !description.trim() || off.length > 0 || lines.some((l) => !l.account)} onClick={() => post.mutate()}>{t("journal.post")}</Button>
        </div>
      </div>
    </Card>
  );
}

function Accounts() {
  const t = useTranslations("ledger");
  const canManage = usePermission("LEDGER_MANAGE");
  const label = useEnumLabel("ledger");
  const qc = useQueryClient();
  const accounts = useQuery({ queryKey: ["ledger", "accounts"], queryFn: ledgerApi.accounts });
  const [code, setCode] = useState("");
  const [name, setName] = useState("");
  const [type, setType] = useState<AccountType>("EXPENSE");
  const create = useMutation({
    mutationFn: () => ledgerApi.createAccount({ code, name, type }),
    onSuccess: () => { notify.success(t("accounts.created")); setCode(""); setName(""); qc.invalidateQueries({ queryKey: ["ledger", "accounts"] }); },
    onError: (e) => notify.error(e),
  });
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("tabs.accounts")} actions={canManage ? (
        <div className="flex flex-wrap items-center gap-2 text-sm">
          <Input aria-label={t("accounts.code")} placeholder={t("accounts.code")} className="w-24" maxLength={20} value={code} onChange={(e) => setCode(e.target.value.toUpperCase())} />
          <Input aria-label={t("accounts.name")} placeholder={t("accounts.name")} className="w-48" maxLength={120} value={name} onChange={(e) => setName(e.target.value)} />
          <Select aria-label={t("type")} value={type} onChange={(e) => setType(e.target.value as AccountType)}>
            {TYPES.map((x) => <option key={x} value={x}>{label(x)}</option>)}
          </Select>
          <Button size="sm" disabled={!code || !name.trim() || create.isPending} onClick={() => create.mutate()}>{t("accounts.create")}</Button>
        </div>
      ) : undefined} />
      <ErrorNote message={accounts.isError ? errorMessage(accounts.error) : null} />
      <DataTable
        caption={t("tabs.accounts")}
        loading={accounts.isPending}
        rows={accounts.data}
        rowKey={(a) => a.code}
        emptyTitle={t("empty")}
        emptyHint={t("emptyHint")}
        columns={[
          { key: "c", header: t("accounts.code"), cell: (a) => <span dir="ltr" className="font-mono">{a.code}</span> },
          { key: "n", header: t("accounts.name"), cell: (a) => <>{a.name}{a.system && <Badge tone="gray" className="ms-2">{t("accounts.system")}</Badge>}</> },
          { key: "t", header: t("type"), cell: (a) => <EnumBadge ns="ledger" value={a.type} /> },
        ]}
      />
    </Card>
  );
}

function PeriodClose() {
  const t = useTranslations("ledger");
  const canManage = usePermission("LEDGER_MANAGE");
  const qc = useQueryClient();
  const lock = useQuery({ queryKey: ["ledger", "lock"], queryFn: ledgerApi.periodLock });
  const [date, setDate] = useState("");
  const save = useMutation({
    mutationFn: () => ledgerApi.lock(date),
    onSuccess: () => { notify.success(t("close.locked")); qc.invalidateQueries({ queryKey: ["ledger"] }); },
    onError: (e) => notify.error(e),
  });
  return (
    <Card>
      <CardHeader title={t("tabs.close")} subtitle={t("close.help")} />
      <div className="space-y-3 px-5 pb-5 text-sm">
        <ErrorNote message={lock.isError ? errorMessage(lock.error) : null} />
        <p>{lock.data ? t("close.current", { date: lock.data.lockedThrough, email: lock.data.lockedByEmail }) : t("close.none")}</p>
        {canManage && (
          <div className="flex items-center gap-2">
            <label className="flex items-center gap-1.5">{t("close.date")} <Input type="date" className="w-40" value={date} onChange={(e) => setDate(e.target.value)} /></label>
            <Button size="sm" disabled={!date || save.isPending} onClick={() => save.mutate()}>{t("close.lock")}</Button>
          </div>
        )}
      </div>
    </Card>
  );
}
