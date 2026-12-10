"use client";

import { Suspense, useEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { keepPreviousData, useMutation, useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import {
  AlertTriangle, Bookmark, ChevronLeft, ChevronRight, Download, Radio, RotateCcw, Search, Sparkles, Trash2, X,
} from "lucide-react";
import { aiApi, paymentsApi, providersApi, type PaymentFilters } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { useLive } from "@/lib/live";
import { notify } from "@/lib/toast";
import { cn, countryName, flag, formatDateTime, formatMoney, formatNumber, timeAgo } from "@/lib/utils";
import {
  Badge, Button, Card, CardBody, Empty, ErrorNote, Input, Label, PageHeader, Select, Skeleton,
} from "@/components/ui/primitives";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import { confirmAction } from "@/components/ui/confirm";
import { useEnumLabel } from "@/components/ui/enum-label";
import { SortHeader, type SortState } from "@/components/ui/sort";
import { PaymentStatusBadge, RiskBadge } from "@/components/ui/status";
import type {
  Payment, PaymentMethod, PaymentSortField, PaymentStatus, RiskLevel, SearchInterpretation,
} from "@/types/api";

const PAGE_SIZE = 25;

const STATUSES: PaymentStatus[] = [
  "INITIATED", "AUTHORIZED", "CAPTURED", "PROCESSING", "SETTLED", "FAILED", "RETRY_PENDING",
  "RETRY_IN_PROGRESS", "RETRY_FAILED", "REFUNDED", "CHARGEBACK", "CANCELLED",
];
const METHODS: PaymentMethod[] = ["CARD", "DIGITAL_WALLET", "BANK_TRANSFER", "REAL_TIME_PAYMENT", "CASH_PICKUP", "BNPL"];
const RISK_LEVELS: RiskLevel[] = ["LOW", "MEDIUM", "HIGH", "CRITICAL"];

type Filters = Omit<PaymentFilters, "page" | "size" | "sort" | "dir">;
type Sort = SortState<PaymentSortField>;
const DEFAULT_SORT: Sort = { key: null, dir: "desc" };

/** Maps the AI's structured interpretation onto the REST filter contract. */
function toFilters(i: SearchInterpretation): Filters {
  return {
    status: i.statuses.length ? i.statuses : undefined,
    provider: i.provider,
    method: i.method,
    risk: i.risk,
    currency: i.currency,
    minAmount: i.minAmount,
    maxAmount: i.maxAmount,
    country: i.country,
    stuck: i.stuck || undefined,
    from: i.lastHours ? new Date(Date.now() - i.lastHours * 3_600_000).toISOString() : undefined,
    q: i.text,
  };
}

/** Sort as sent to the API: nothing for the default (newest first). */
function sortParams(sort: Sort): Pick<PaymentFilters, "sort" | "dir"> {
  return sort.key ? { sort: sort.key, dir: sort.dir } : {};
}

/** Translated payment-method label; the shared enum table does not cover every method yet. */
function useMethodLabel() {
  const t = useTranslations("payments.methods");
  const label = useEnumLabel();
  return (m?: string | null) => (m && t.has(m) ? t(m) : label("method", m));
}

interface Chip { key: string; label: string; remove: (f: Filters) => Filters }

function useFilterChips() {
  const t = useTranslations("payments.chips");
  const label = useEnumLabel();
  const method = useMethodLabel();
  return (f: Filters): Chip[] => {
    const chips: Chip[] = [];
    const drop = (key: keyof Filters) => (cur: Filters) => ({ ...cur, [key]: undefined });
    f.status?.forEach((s) =>
      chips.push({
        key: `status-${s}`,
        label: label("paymentStatus", s),
        remove: (cur) => {
          const next = (cur.status ?? []).filter((x) => x !== s);
          return { ...cur, status: next.length ? next : undefined };
        },
      }),
    );
    if (f.provider) chips.push({ key: "provider", label: t("provider", { value: f.provider }), remove: drop("provider") });
    if (f.method) chips.push({ key: "method", label: t("method", { value: method(f.method) }), remove: drop("method") });
    if (f.risk) chips.push({ key: "risk", label: t("risk", { value: label("risk", f.risk) }), remove: drop("risk") });
    if (f.currency) chips.push({ key: "currency", label: t("currency", { value: f.currency }), remove: drop("currency") });
    if (f.minAmount !== undefined) chips.push({ key: "min", label: t("min", { value: formatNumber(f.minAmount) }), remove: drop("minAmount") });
    if (f.maxAmount !== undefined) chips.push({ key: "max", label: t("max", { value: formatNumber(f.maxAmount) }), remove: drop("maxAmount") });
    if (f.country) chips.push({ key: "country", label: `${flag(f.country)} ${countryName(f.country)}`, remove: drop("country") });
    if (f.stuck) chips.push({ key: "stuck", label: t("stuck"), remove: drop("stuck") });
    if (f.from) chips.push({ key: "from", label: t("since", { value: formatDateTime(f.from) }), remove: drop("from") });
    if (f.q) chips.push({ key: "q", label: t("text", { value: f.q }), remove: drop("q") });
    return chips;
  };
}

// ------------------------------------------------------------------ saved views (localStorage)
const VIEWS_KEY = "payops-payment-views";
const VIEWS_EVENT = "payops-payment-views-change";

interface SavedView { name: string; filters: Filters; sort: Sort }

function subscribeViews(onChange: () => void) {
  window.addEventListener("storage", onChange);
  window.addEventListener(VIEWS_EVENT, onChange);
  return () => {
    window.removeEventListener("storage", onChange);
    window.removeEventListener(VIEWS_EVENT, onChange);
  };
}

function readViewsRaw() {
  try {
    return localStorage.getItem(VIEWS_KEY);
  } catch {
    return null;
  }
}

function parseViews(raw: string | null): SavedView[] {
  if (!raw) return [];
  try {
    const parsed: unknown = JSON.parse(raw);
    return Array.isArray(parsed)
      ? parsed.filter((v): v is SavedView => !!v && typeof v === "object" && typeof (v as SavedView).name === "string")
      : [];
  } catch {
    return [];
  }
}

function writeViews(views: SavedView[]) {
  try {
    localStorage.setItem(VIEWS_KEY, JSON.stringify(views));
  } finally {
    window.dispatchEvent(new Event(VIEWS_EVENT));
  }
}

function useSavedViews() {
  const raw = useSyncExternalStore(subscribeViews, readViewsRaw, () => null);
  return useMemo(() => parseViews(raw), [raw]);
}

// ------------------------------------------------------------------ page
export default function PaymentsPage() {
  const t = useTranslations("payments.list");
  const [filters, setFilters] = useState<Filters>({});
  const [sort, setSort] = useState<Sort>(DEFAULT_SORT);
  const [page, setPage] = useState(0);
  const [live, setLive] = useState(false);
  const [interpretation, setInterpretation] = useState<SearchInterpretation | null>(null);
  const [exporting, setExporting] = useState(false);

  const applyFilters = (next: Filters) => {
    setFilters(next);
    setPage(0);
  };

  const onSort = (key: PaymentSortField) => {
    setSort((s) => (s.key === key ? { key, dir: s.dir === "asc" ? "desc" : "asc" } : { key, dir: key === "CUSTOMER" ? "asc" : "desc" }));
    setPage(0);
  };

  const applyView = (view: SavedView) => {
    setFilters(view.filters ?? {});
    setSort(view.sort ?? DEFAULT_SORT);
    setPage(0);
    setInterpretation(null);
  };

  const interpret = useMutation({
    mutationFn: (query: string) => aiApi.interpret(query),
    onSuccess: (result) => {
      setInterpretation(result);
      applyFilters(toFilters(result));
    },
  });

  const payments = useQuery({
    queryKey: ["payments", "search", filters, sort, page],
    queryFn: () => paymentsApi.search({ ...filters, ...sortParams(sort), page, size: PAGE_SIZE }),
    placeholderData: keepPreviousData,
    refetchInterval: live ? 10_000 : false,
  });

  const exportAll = async () => {
    setExporting(true);
    try {
      await paymentsApi.exportCsv({ ...filters, ...sortParams(sort) });
      notify.success(t("exportDone"));
    } catch (e) {
      notify.error(e);
    } finally {
      setExporting(false);
    }
  };

  const reset = () => {
    setInterpretation(null);
    applyFilters({});
  };

  return (
    <div className="space-y-5">
      <PageHeader
        title={t("title")}
        subtitle={t("subtitle")}
        actions={
          <>
            <LiveToggle live={live} onToggle={() => setLive((v) => !v)} since={payments.dataUpdatedAt} />
            <Button
              variant="secondary"
              size="sm"
              onClick={exportAll}
              loading={exporting}
              disabled={!payments.data?.totalItems}
              title={t("exportTitle")}
            >
              {!exporting && <Download className="h-4 w-4" aria-hidden />} {t("exportCsv")}
            </Button>
          </>
        }
      />

      <Suspense fallback={null}>
        <AskFromUrl onAsk={(q) => interpret.mutate(q)} />
      </Suspense>

      <SmartSearch
        loading={interpret.isPending}
        error={interpret.isError ? errorMessage(interpret.error) : null}
        interpretation={interpretation}
        onAsk={(q) => interpret.mutate(q)}
        onDismiss={() => setInterpretation(null)}
      />

      <FilterBar filters={filters} onChange={applyFilters} />

      <div className="flex flex-wrap items-start justify-between gap-3">
        <ActiveChips filters={filters} onChange={applyFilters} onReset={reset} />
        <SavedViews filters={filters} sort={sort} onApply={applyView} />
      </div>

      <ErrorNote message={payments.isError ? errorMessage(payments.error) : null} />

      <Card className="overflow-hidden">
        <PaymentsTable rows={payments.data?.items} loading={payments.isPending} sort={sort} onSort={onSort} />
        {payments.data && (
          <Pagination
            page={payments.data.page}
            totalPages={payments.data.totalPages}
            totalItems={payments.data.totalItems}
            size={payments.data.size}
            fetching={payments.isFetching}
            onPage={setPage}
          />
        )}
      </Card>
    </div>
  );
}

/** Runs a smart search once when the page is opened with `?ask=`. */
function AskFromUrl({ onAsk }: { onAsk: (query: string) => void }) {
  const ask = useSearchParams().get("ask");
  const handled = useRef<string | null>(null);
  useEffect(() => {
    if (ask && handled.current !== ask) {
      handled.current = ask;
      onAsk(ask);
    }
  }, [ask, onAsk]);
  return null;
}

// ------------------------------------------------------------------ smart search
function SmartSearch({ loading, error, interpretation, onAsk, onDismiss }: {
  loading: boolean;
  error: string | null;
  interpretation: SearchInterpretation | null;
  onAsk: (query: string) => void;
  onDismiss: () => void;
}) {
  const t = useTranslations("payments.smart");
  const [query, setQuery] = useState("");
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (query.trim()) onAsk(query.trim());
  };

  return (
    <Card className="border-jade-500/20">
      <CardBody className="space-y-3">
        <form onSubmit={submit} className="flex flex-col gap-2 sm:flex-row">
          <div className="relative flex-1">
            <Sparkles className="pointer-events-none absolute start-3 top-1/2 h-4 w-4 -translate-y-1/2 text-jade-400" aria-hidden />
            <Input
              aria-label={t("ariaLabel")}
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t("placeholder")}
              className="ps-9"
            />
          </div>
          <Button type="submit" loading={loading} disabled={!query.trim()}>
            <Search className="h-4 w-4" aria-hidden /> {t("ask")}
          </Button>
        </form>
        <ErrorNote message={error} />
        {interpretation && (
          <div className="flex items-start justify-between gap-3 rounded-lg border border-jade-500/20 bg-jade-500/5 px-3 py-2 text-sm" aria-live="polite">
            <div className="flex items-start gap-2">
              <Sparkles className="mt-0.5 h-4 w-4 shrink-0 text-brass-400" aria-hidden />
              <p>
                {interpretation.explanation}{" "}
                <Badge tone="brass" className="ms-1 align-middle">{interpretation.engine}</Badge>
              </p>
            </div>
            <button onClick={onDismiss} aria-label={t("dismiss")} className="cursor-pointer text-muted hover:text-foreground">
              <X className="h-4 w-4" aria-hidden />
            </button>
          </div>
        )}
      </CardBody>
    </Card>
  );
}

// ------------------------------------------------------------------ manual filters
function FilterBar({ filters, onChange }: { filters: Filters; onChange: (f: Filters) => void }) {
  const t = useTranslations("payments.filters");
  const label = useEnumLabel();
  const method = useMethodLabel();
  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list });
  const [text, setText] = useState(filters.q ?? "");
  const [prevQ, setPrevQ] = useState(filters.q);
  if (prevQ !== filters.q) {
    // keep the text box in sync when the AI, a chip or a saved view changes the query
    setPrevQ(filters.q);
    setText(filters.q ?? "");
  }

  const set = <K extends keyof Filters>(key: K, value: Filters[K]) => onChange({ ...filters, [key]: value });

  return (
    <Card>
      <CardBody className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-6">
        <form
          className="lg:col-span-2"
          role="search"
          onSubmit={(e) => {
            e.preventDefault();
            set("q", text.trim() || undefined);
          }}
        >
          <Label htmlFor="pay-q">{t("search")}</Label>
          <Input id="pay-q" value={text} onChange={(e) => setText(e.target.value)} placeholder={t("searchPlaceholder")} />
        </form>
        <div>
          <Label htmlFor="pay-status">{t("status")}</Label>
          <Select
            id="pay-status"
            className="w-full"
            value=""
            onChange={(e) => {
              const s = e.target.value as PaymentStatus;
              if (s && !filters.status?.includes(s)) set("status", [...(filters.status ?? []), s]);
            }}
          >
            <option value="">{filters.status?.length ? t("statusSelected", { count: filters.status.length }) : t("anyStatus")}</option>
            {STATUSES.filter((s) => !filters.status?.includes(s)).map((s) => (
              <option key={s} value={s}>{label("paymentStatus", s)}</option>
            ))}
          </Select>
        </div>
        <div>
          <Label htmlFor="pay-provider">{t("provider")}</Label>
          <Select
            id="pay-provider"
            className="w-full"
            value={filters.provider ?? ""}
            onChange={(e) => set("provider", e.target.value || undefined)}
          >
            <option value="">{t("allProviders")}</option>
            {providers.data?.map((p) => <option key={p.code} value={p.code}>{p.name}</option>)}
          </Select>
        </div>
        <div>
          <Label htmlFor="pay-method">{t("method")}</Label>
          <Select
            id="pay-method"
            className="w-full"
            value={filters.method ?? ""}
            onChange={(e) => set("method", (e.target.value || undefined) as PaymentMethod | undefined)}
          >
            <option value="">{t("allMethods")}</option>
            {METHODS.map((m) => <option key={m} value={m}>{method(m)}</option>)}
          </Select>
        </div>
        <div className="flex items-end gap-3">
          <div className="flex-1">
            <Label htmlFor="pay-risk">{t("risk")}</Label>
            <Select
              id="pay-risk"
              className="w-full"
              value={filters.risk ?? ""}
              onChange={(e) => set("risk", (e.target.value || undefined) as RiskLevel | undefined)}
            >
              <option value="">{t("anyRisk")}</option>
              {RISK_LEVELS.map((r) => <option key={r} value={r}>{label("risk", r)}</option>)}
            </Select>
          </div>
          <Button
            type="button"
            variant={filters.stuck ? "outline" : "secondary"}
            aria-pressed={!!filters.stuck}
            onClick={() => set("stuck", filters.stuck ? undefined : true)}
            title={t("stuckTitle")}
          >
            <AlertTriangle className="h-4 w-4" aria-hidden /> {t("stuck")}
          </Button>
        </div>
      </CardBody>
    </Card>
  );
}

function ActiveChips({ filters, onChange, onReset }: { filters: Filters; onChange: (f: Filters) => void; onReset: () => void }) {
  const t = useTranslations("payments.filters");
  const chips = useFilterChips()(filters);
  if (!chips.length) return <div />;
  return (
    <div className="flex flex-wrap items-center gap-2" role="group" aria-label={t("active")}>
      {chips.map((c) => (
        <span key={c.key} className="inline-flex items-center gap-1 rounded-full border border-jade-500/30 bg-jade-500/10 py-0.5 ps-2.5 pe-1 text-xs text-jade-400">
          <span className="ltr-nums">{c.label}</span>
          <button
            onClick={() => onChange(c.remove(filters))}
            aria-label={t("removeFilter", { label: c.label })}
            className="cursor-pointer rounded-full p-0.5 hover:bg-jade-500/20"
          >
            <X className="h-3 w-3" aria-hidden />
          </button>
        </span>
      ))}
      <Button variant="ghost" size="sm" onClick={onReset}>
        <RotateCcw className="h-3.5 w-3.5" aria-hidden /> {t("clearAll")}
      </Button>
    </div>
  );
}

// ------------------------------------------------------------------ saved views
function SavedViews({ filters, sort, onApply }: { filters: Filters; sort: Sort; onApply: (v: SavedView) => void }) {
  const t = useTranslations("payments.views");
  const tc = useTranslations("common.actions");
  const views = useSavedViews();
  const [selected, setSelected] = useState("");
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const current = views.find((v) => v.name === selected);

  const save = (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = name.trim();
    if (!trimmed) return;
    writeViews([...views.filter((v) => v.name !== trimmed), { name: trimmed, filters, sort }]);
    setSelected(trimmed);
    setOpen(false);
    notify.success(t("saved", { name: trimmed }));
  };

  const remove = async () => {
    if (!current) return;
    const ok = await confirmAction({
      title: t("deleteTitle", { name: current.name }),
      description: t("deleteDescription"),
      confirmLabel: t("delete"),
      tone: "danger",
    });
    if (!ok) return;
    writeViews(views.filter((v) => v.name !== current.name));
    setSelected("");
    notify.success(t("deleted"));
  };

  return (
    <div className="flex items-center gap-2" role="group" aria-label={t("label")}>
      <Select
        id="pay-views"
        aria-label={t("label")}
        className="w-48"
        value={current ? current.name : ""}
        onChange={(e) => {
          const view = views.find((v) => v.name === e.target.value);
          setSelected(e.target.value);
          if (view) {
            onApply(view);
            notify.success(t("applied", { name: view.name }));
          }
        }}
      >
        <option value="">{views.length ? t("choose") : t("none")}</option>
        {views.map((v) => <option key={v.name} value={v.name}>{v.name}</option>)}
      </Select>
      {current && (
        <Button variant="ghost" size="icon" onClick={remove} aria-label={t("delete")} title={t("delete")}>
          <Trash2 className="h-4 w-4" aria-hidden />
        </Button>
      )}
      <Dialog open={open} onOpenChange={setOpen}>
        <Button
          variant="secondary"
          size="sm"
          onClick={() => {
            setName(current?.name ?? "");
            setOpen(true);
          }}
        >
          <Bookmark className="h-4 w-4" aria-hidden /> {t("save")}
        </Button>
        <DialogContent title={t("saveTitle")} description={t("saveDescription")}>
          <form onSubmit={save} className="space-y-4">
            <div>
              <Label htmlFor="pay-view-name">{t("name")}</Label>
              <Input
                id="pay-view-name"
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder={t("namePlaceholder")}
                maxLength={60}
                required
                aria-required
                autoFocus
              />
            </div>
            <div className="flex justify-end gap-2">
              <DialogClose asChild>
                <Button type="button" variant="ghost">{tc("cancel")}</Button>
              </DialogClose>
              <Button type="submit" disabled={!name.trim()}>{t("save")}</Button>
            </div>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  );
}

// ------------------------------------------------------------------ live toggle
function LiveToggle({ live, onToggle, since }: { live: boolean; onToggle: () => void; since: number }) {
  const t = useTranslations("payments.live");
  const feed = useLive((s) => s.feed);
  const fresh = useMemo(() => feed.filter((p) => Date.parse(p.createdAt) > since).length, [feed, since]);
  return (
    <div className="flex items-center gap-2">
      <span aria-live="polite">
        {live && fresh > 0 && <Badge tone="jade" dot>{t("newPayments", { count: fresh })}</Badge>}
      </span>
      <Button variant={live ? "outline" : "secondary"} size="sm" onClick={onToggle} aria-pressed={live}>
        <Radio className={cn("h-4 w-4", live && "animate-pulse")} aria-hidden /> {live ? t("live") : t("goLive")}
      </Button>
    </div>
  );
}

// ------------------------------------------------------------------ table
function PaymentsTable({ rows, loading, sort, onSort }: {
  rows?: Payment[]; loading: boolean; sort: Sort; onSort: (key: PaymentSortField) => void;
}) {
  const t = useTranslations("payments");
  const method = useMethodLabel();
  if (loading) {
    return (
      <div className="space-y-2 p-5">
        {Array.from({ length: 8 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}
      </div>
    );
  }
  if (!rows?.length) {
    return <Empty icon={<Search className="h-6 w-6" aria-hidden />} title={t("list.emptyTitle")} hint={t("list.emptyHint")} />;
  }
  const columns: Partial<Record<PaymentSortField, string>> = {
    CREATED_AT: t("table.created"), AMOUNT: t("table.amount"), STATUS: t("table.status"),
    RISK_SCORE: t("table.risk"), LATENCY: t("table.latency"),
  };
  const th = "px-4 py-3 font-medium";
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[960px] text-sm">
        <caption className="sr-only">
          {t("list.tableCaption", {
            sort: sort.key ? t("list.sortedBy", { column: columns[sort.key] ?? sort.key, dir: sort.dir }) : t("list.sortDefault"),
          })}
        </caption>
        <thead>
          <tr className="border-b border-border text-start text-xs uppercase tracking-wider text-muted">
            <th scope="col" className={cn(th, "text-start")}>{t("table.reference")}</th>
            <SortHeader label={t("table.created")} column="CREATED_AT" sort={sort} onSort={onSort} className={cn(th, "text-start")} />
            <SortHeader label={t("table.amount")} column="AMOUNT" sort={sort} onSort={onSort} className={cn(th, "text-end")} align="end" />
            <th scope="col" className={cn(th, "text-start")}>{t("table.provider")}</th>
            <th scope="col" className={cn(th, "text-start")}>{t("table.method")}</th>
            <th scope="col" className={cn(th, "text-start")}>{t("table.country")}</th>
            <SortHeader label={t("table.status")} column="STATUS" sort={sort} onSort={onSort} className={cn(th, "text-start")} />
            <SortHeader label={t("table.risk")} column="RISK_SCORE" sort={sort} onSort={onSort} className={cn(th, "text-start")} />
            <SortHeader label={t("table.latency")} column="LATENCY" sort={sort} onSort={onSort} className={cn(th, "text-end")} align="end" />
          </tr>
        </thead>
        <tbody>
          {rows.map((p) => (
            <tr
              key={p.reference}
              className={cn(
                "border-b border-border/60 transition-colors hover:bg-surface-2/60",
                p.stuck && "bg-warning/5 shadow-[inset_3px_0_0_var(--color-warning)] rtl:shadow-[inset_-3px_0_0_var(--color-warning)]",
              )}
            >
              <td className="px-4 py-2.5">
                <Link href={`/payments/${encodeURIComponent(p.reference)}`} className="font-mono text-xs text-jade-400 hover:underline" dir="ltr">
                  {p.reference}
                </Link>
                {p.stuck && <Badge tone="amber" className="ms-2">{t("table.stuck")}</Badge>}
              </td>
              <td className="px-4 py-2.5 whitespace-nowrap text-muted" title={formatDateTime(p.createdAt)}>{timeAgo(p.createdAt)}</td>
              <td className="px-4 py-2.5 text-end font-medium tabular-nums">
                <span className="ltr-nums">{formatMoney(p.amount, p.currency)}</span>
              </td>
              <td className="px-4 py-2.5">{p.providerName}</td>
              <td className="px-4 py-2.5 text-muted">
                {method(p.method)}{p.cardLast4 && <span className="ltr-nums"> ·{p.cardLast4}</span>}
              </td>
              <td className="px-4 py-2.5" title={p.country}>
                <span aria-hidden>{flag(p.country)}</span> <span className="text-xs text-muted">{countryName(p.country)}</span>
              </td>
              <td className="px-4 py-2.5"><PaymentStatusBadge status={p.status} /></td>
              <td className="px-4 py-2.5"><RiskBadge level={p.riskLevel} score={p.riskScore} /></td>
              <td className="px-4 py-2.5 text-end tabular-nums text-muted">
                {p.latencyMs !== undefined ? <span className="ltr-nums">{t("table.ms", { value: formatNumber(p.latencyMs) })}</span> : "—"}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function Pagination({ page, totalPages, totalItems, size, fetching, onPage }: {
  page: number; totalPages: number; totalItems: number; size: number; fetching: boolean; onPage: (p: number) => void;
}) {
  const t = useTranslations("payments.list");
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
